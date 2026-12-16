#ifndef AUDIO_ENGINE_H
#define AUDIO_ENGINE_H

#include <oboe/Oboe.h>
#include "AudioEngineCore.h"
#include <atomic>
#include <memory>
#include <mutex>
#include <android/performance_hint.h>
#include <time.h>

class AudioEngine : public oboe::AudioStreamCallback {
public:
    AudioEngine();
    ~AudioEngine();

    bool start();
    void stop();
    void refreshInputStreamState();
    void setOutputDevice(int32_t deviceId);

    AudioEngineCore& getCore() { return *mCore; }

    oboe::DataCallbackResult onAudioReady(oboe::AudioStream *audioStream,
                                          void *audioData,
                                          int32_t numFrames) override;

    void onErrorAfterClose(oboe::AudioStream *audioStream,
                           oboe::Result result) override;
    int getAudioThreadTid() const { return mAudioThreadTid.load(std::memory_order_relaxed); }

private:
    bool startLocked();
    void stopLocked();

    std::atomic<int> mAudioThreadTid{-1};
    std::atomic<int32_t> mOutputDeviceId{0};            /* requested device; 0 = system default */
    std::atomic<int32_t> mActiveOutputDeviceId{0};      /* device the current stream actually opened on */
    std::mutex mStreamMutex;
    std::unique_ptr<AudioEngineCore> mCore;
    std::shared_ptr<oboe::AudioStream> mOutputStream;
    std::shared_ptr<oboe::AudioStream> mInputStream;
    // ADPF Native Support & Function Pointers (v3.1.25)
    typedef APerformanceHintManager* (*APHint_getManagerFn)();
    typedef APerformanceHintSession* (*APHint_createSessionFn)(APerformanceHintManager*, const int32_t*, size_t, int64_t);
    typedef int (*APHint_reportActualWorkDurationFn)(APerformanceHintSession*, int64_t);
    typedef void (*APHint_closeSessionFn)(APerformanceHintSession*);

    void* mLibAndroid = nullptr;
    APerformanceHintManager* mAdpfManager = nullptr;
    APerformanceHintSession* mAdpfSession = nullptr;
    APHint_getManagerFn mGetManagerFn = nullptr;
    APHint_createSessionFn mCreateSessionFn = nullptr;
    APHint_reportActualWorkDurationFn mReportDurationFn = nullptr;
    APHint_closeSessionFn mCloseSessionFn = nullptr;
    
    int64_t mTargetDurationNs = 0;
    std::atomic<bool> mAdpfInitialized{false};
};

#endif // AUDIO_ENGINE_H
