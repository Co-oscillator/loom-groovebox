#ifndef MAC_AUDIO_ENGINE_H
#define MAC_AUDIO_ENGINE_H

#include <AudioUnit/AudioUnit.h>
#include <AudioToolbox/AudioToolbox.h>
#include "AudioEngineCore.h"
#include <memory>
#include <mutex>
#include <vector>

class MacAudioEngine {
public:
    MacAudioEngine();
    ~MacAudioEngine();

    bool start();
    void stop();
    void refreshInputStreamState();
    void setOutputDevice(int32_t deviceId) { (void)deviceId; }
    int getAudioThreadTid() const { return -1; }

    AudioEngineCore& getCore() { return *mCore; }

private:
    bool startOutput();
    bool startInput();
    void stopInputLocked();
    void stopLocked();

    static OSStatus audioCallback(void *inRefCon,
                                AudioUnitRenderActionFlags *ioActionFlags,
                                const AudioTimeStamp *inTimeStamp,
                                UInt32 inBusNumber,
                                UInt32 inNumberFrames,
                                AudioBufferList *ioData);

    std::mutex mStateMutex;
    std::unique_ptr<AudioEngineCore> mCore;
    AudioComponentInstance mAudioUnit = nullptr;
    AudioComponentInstance mInputUnit = nullptr;
    bool mIsRunning = false;
    bool mOutputRunning = false;
    bool mInputRunning = false;
    double mSampleRate = 48000.0;
    
    // Pre-allocated input scratch buffer owned for engine lifetime
    std::vector<float> mInputBuffer;

    static OSStatus inputCallback(void *inRefCon,
                                 AudioUnitRenderActionFlags *ioActionFlags,
                                 const AudioTimeStamp *inTimeStamp,
                                 UInt32 inBusNumber,
                                 UInt32 inNumberFrames,
                                 AudioBufferList *ioData);
};

#endif // MAC_AUDIO_ENGINE_H
