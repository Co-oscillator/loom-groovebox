#ifndef FLANGER_FX_H
#define FLANGER_FX_H

#include "../Utils.h"
#include <algorithm>
#include <cmath>
#include <vector>

class FlangerFx {
public:
  FlangerFx() {
    mBuffer.resize(2048, 0.0f); // 2048 samples (~42ms @ 48k, >= max 17ms)
  }

  float processSample(float input, float sampleRate) {
    if (mMix <= 0.001f)
      return 0.0f; // Return 0 if not active (send effect logic)

    // LFO
    mPhase += mRate / sampleRate;
    if (mPhase >= 1.0f)
      mPhase -= floorf(mPhase);

    float lfoVal = 0.5f * (1.0f + FastSine::get(mPhase)); // 0..1

    // Delay Time
    float currentDelay = mBaseDelay + 0.006f * mDepth * lfoVal;
    float delaySamples = std::clamp(currentDelay * sampleRate, 0.0f, 2046.0f);

    // Read Pointer (power-of-2 mask)
    float readPos = (float)mWritePos - delaySamples;
    if (readPos < 0.0f)
      readPos += 2048.0f;

    int i0 = static_cast<int>(readPos) & 2047;
    int i1 = (i0 + 1) & 2047;
    float frac = readPos - (float)((int)readPos);

    float delayed = mBuffer[i0] * (1.0f - frac) + mBuffer[i1] * frac;

    // Write w/ fast saturation to prevent feedback explosion
    float toWrite = input + fast_tanh(delayed * mFeedback);
    if (std::abs(toWrite) < 1.0e-15f)
      toWrite = 0.0f;
    mBuffer[mWritePos] = toWrite;
    mWritePos = (mWritePos + 1) & 2047;

    return delayed * mMix;
  }

  void processBlock(float *inOut, int numFrames, float sampleRate) {
    for (int i = 0; i < numFrames; ++i) {
      inOut[i] = processSample(inOut[i], sampleRate);
    }
  }

  float process(float input, float sampleRate) {
    return processSample(input, sampleRate);
  }

  void setParameters(float rate, float depth, float feedback, float mix) {
    setRate(rate);
    setDepth(depth);
    setFeedback(feedback);
    setMix(mix);
  }

  void clear() {
    std::fill(mBuffer.begin(), mBuffer.end(), 0.0f);
    mWritePos = 0;
    mPhase = 0.0f;
  }

  void setRate(float v) { mRate = 0.05f + (v * v * v) * 5.0f; }
  void setDepth(float v) { mDepth = v; }
  void setFeedback(float v) { mFeedback = v * 0.95f; }
  void setDelay(float v) {
    mBaseDelay = 0.001f + v * 0.010f;
  } // 1ms - 11ms window
  void setMix(float v) { mMix = v; }

private:
  std::vector<float> mBuffer;
  int mWritePos = 0;
  float mPhase = 0.0f;

  float mRate = 0.5f;
  float mDepth = 0.8f;
  float mFeedback = 0.5f;
  float mMix = 0.0f;
  float mBaseDelay = 0.001f;
};

#endif
