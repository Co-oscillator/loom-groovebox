#include "AudioEngine.h"
#include "DenormalDisabler.h"
#include <android/log.h>
#include <dlfcn.h>
#include <unistd.h>
#include <sys/resource.h>

#undef LOG_TAG
#define LOG_TAG "AudioEngine"

AudioEngine::AudioEngine() {
    mCore = std::make_unique<AudioEngineCore>();
}

AudioEngine::~AudioEngine() {
    stop();
    if (mLibAndroid) {
        dlclose(mLibAndroid);
        mLibAndroid = nullptr;
    }
}

bool AudioEngine::start() {
    std::lock_guard<std::mutex> lock(mStreamMutex);
    return startLocked();
}

bool AudioEngine::startLocked() {
    const int32_t requested = mOutputDeviceId.load();

    // Idempotent: if output stream is already running on the requested device, do nothing.
    if (mOutputStream && mOutputStream->getState() == oboe::StreamState::Started &&
        (requested == 0 || mActiveOutputDeviceId.load() == requested)) {
        return true;
    }

    // Close any stale streams
    stopLocked();

    auto openOutput = [&](int32_t deviceId) -> oboe::Result {
        oboe::AudioStreamBuilder outBuilder;
        outBuilder.setDirection(oboe::Direction::Output);
        outBuilder.setPerformanceMode(oboe::PerformanceMode::LowLatency);
        outBuilder.setSharingMode(oboe::SharingMode::Exclusive);
        outBuilder.setFormat(oboe::AudioFormat::Float);
        outBuilder.setChannelCount(2);
        outBuilder.setSampleRate(48000);
        outBuilder.setCallback(this);
        if (deviceId > 0) outBuilder.setDeviceId(deviceId);
        return outBuilder.openStream(mOutputStream);
    };

    int32_t openedDevice = requested;
    oboe::Result result = openOutput(requested);
    if (result != oboe::Result::OK && requested != 0) {
        LOGE("Failed to open output device %d (%s); falling back to system default",
             requested, oboe::convertToText(result));
        mOutputStream.reset();
        openedDevice = 0;
        result = openOutput(0);
    }
    if (result != oboe::Result::OK) {
        LOGE("Failed to open output stream. Error: %s", oboe::convertToText(result));
        mActiveOutputDeviceId.store(0);
        return false;
    }
    mActiveOutputDeviceId.store(openedDevice);

    // Request 4x burst size to provide a massive safety margin for the OS scheduler
    // when the CPU is throttled or under high load (60%+).
    mOutputStream->setBufferSizeInFrames(mOutputStream->getFramesPerBurst() * 4);

    // Open Input Stream
    oboe::AudioStreamBuilder inBuilder;
    inBuilder.setDirection(oboe::Direction::Input);
    inBuilder.setPerformanceMode(oboe::PerformanceMode::LowLatency);
    inBuilder.setSharingMode(oboe::SharingMode::Exclusive);
    inBuilder.setFormat(oboe::AudioFormat::Float);
    inBuilder.setChannelCount(1); // Mic is mono
    inBuilder.setSampleRate(mOutputStream->getSampleRate());
    inBuilder.setInputPreset(oboe::InputPreset::Camcorder);
    inBuilder.setCallback(this);

    result = inBuilder.openStream(mInputStream);
    if (result != oboe::Result::OK) {
        LOGE("Failed to open input stream. Error: %s. Continuing with output only.", oboe::convertToText(result));
        mInputStream.reset();
    }

    // Update Core with actual sample rate
    mCore->updateSampleRate((float)mOutputStream->getSampleRate());

    // --- ADPF Symbol Resolution (resolve once) ---
    if (!mLibAndroid) {
        mLibAndroid = dlopen("libandroid.so", RTLD_NOW | RTLD_LOCAL);
        if (mLibAndroid) {
            mGetManagerFn = (APHint_getManagerFn)dlsym(mLibAndroid, "APerformanceHintManager_getManager");
            mCreateSessionFn = (APHint_createSessionFn)dlsym(mLibAndroid, "APerformanceHintManager_createSession");
            mReportDurationFn = (APHint_reportActualWorkDurationFn)dlsym(mLibAndroid, "APerformanceHintSession_reportActualWorkDuration");
            mCloseSessionFn = (APHint_closeSessionFn)dlsym(mLibAndroid, "APerformanceHintSession_close");

            if (mGetManagerFn && mCreateSessionFn && mReportDurationFn) {
                mAdpfManager = mGetManagerFn();
            }
        }
    }

    if (mInputStream && mCore->isInputNeeded()) {
        result = mInputStream->requestStart();
        if (result != oboe::Result::OK) {
            LOGE("Failed to start input stream: %s", oboe::convertToText(result));
            mInputStream->close();
            mInputStream.reset();
        }
    }

    result = mOutputStream->requestStart();
    if (result != oboe::Result::OK) {
        LOGE("Failed to start output stream: %s", oboe::convertToText(result));
        stopLocked();
        return false;
    }

    LOGD("Audio engine started: Out=%d Hz, In=%s",
         mOutputStream->getSampleRate(), mInputStream ? "Active" : "Failed");
    return true;
}

void AudioEngine::stop() {
    std::lock_guard<std::mutex> lock(mStreamMutex);
    stopLocked();
}

void AudioEngine::setOutputDevice(int32_t deviceId) {
    if (deviceId < 0) deviceId = 0;
    std::lock_guard<std::mutex> lock(mStreamMutex);
    const int32_t target = mOutputDeviceId.load();
    if (deviceId == target && (deviceId == 0 || mActiveOutputDeviceId.load() == deviceId))
        return;
    mOutputDeviceId.store(deviceId);
    const bool running = mOutputStream && mOutputStream->getState() == oboe::StreamState::Started;
    if (!running)
        return;
    if (mActiveOutputDeviceId.load() == deviceId)
        return;
    LOGD("Switching audio output device to %d", deviceId);
    stopLocked();
    if (!startLocked())
        LOGE("Failed to start audio on output device %d", deviceId);
}

void AudioEngine::stopLocked() {
    mActiveOutputDeviceId.store(0);
    if (mOutputStream) {
        mOutputStream->stop();
        mOutputStream->close();
        mOutputStream.reset();
    }
    if (mInputStream) {
        mInputStream->stop();
        mInputStream->close();
        mInputStream.reset();
    }
    if (mAdpfSession && mCloseSessionFn) {
        mCloseSessionFn(mAdpfSession);
    }
    mAdpfSession = nullptr;
    mAdpfInitialized.store(false, std::memory_order_release);
    mAudioThreadTid.store(-1, std::memory_order_relaxed);
}

void AudioEngine::refreshInputStreamState() {
    std::lock_guard<std::mutex> lock(mStreamMutex);
    if (!mInputStream) return;

    bool needed = mCore->isInputNeeded();
    oboe::StreamState state = mInputStream->getState();

    if (needed && state == oboe::StreamState::Open) {
        LOGD("Starting input stream (dynamic)");
        mInputStream->requestStart();
    }
}

oboe::DataCallbackResult AudioEngine::onAudioReady(oboe::AudioStream *audioStream,
                                                   void *audioData,
                                                   int32_t numFrames) {
    DenormalDisabler disabler;
    if (audioStream->getDirection() != oboe::Direction::Output) {
        if (!mCore->isInputNeeded()) {
            return oboe::DataCallbackResult::Continue;
        }
        mCore->pushInputSamples(static_cast<const float *>(audioData), numFrames, 1);
        return oboe::DataCallbackResult::Continue;
    }

    // Initialize ADPF session on first Output callback once TID is known
    if (!mAdpfInitialized.load(std::memory_order_acquire)) {
        const int tid = gettid();
        mAudioThreadTid.store(tid, std::memory_order_relaxed);
#ifdef __ANDROID__
        setpriority(PRIO_PROCESS, 0, -19);
#endif
        if (mAdpfManager && mCreateSessionFn) {
            int32_t tids[1] = { tid };
            mTargetDurationNs = static_cast<int64_t>(numFrames * 1000000000LL / std::max(1, audioStream->getSampleRate()));
            mAdpfSession = mCreateSessionFn(mAdpfManager, tids, 1, mTargetDurationNs);
        }
        mAdpfInitialized.store(true, std::memory_order_release);
    }

    struct timespec startTime{}, endTime{};
    const bool trackAdpf = (mAdpfSession != nullptr && mReportDurationFn != nullptr);
    if (trackAdpf) {
        clock_gettime(CLOCK_MONOTONIC, &startTime);
    }

    mCore->render(static_cast<float *>(audioData), numFrames);

    if (trackAdpf) {
        clock_gettime(CLOCK_MONOTONIC, &endTime);
        int64_t actualDurationNs = (endTime.tv_sec - startTime.tv_sec) * 1000000000LL +
                                   (endTime.tv_nsec - startTime.tv_nsec);
        if (actualDurationNs >= 0) {
            mReportDurationFn(mAdpfSession, actualDurationNs);
        }
    }
    return oboe::DataCallbackResult::Continue;
}

void AudioEngine::onErrorAfterClose(oboe::AudioStream *audioStream, oboe::Result result) {
    if (result == oboe::Result::ErrorDisconnected) {
        LOGE("Audio stream disconnected, restarting...");
        mActiveOutputDeviceId.store(0);
        start();
    }
}
