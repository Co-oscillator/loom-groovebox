#ifndef CHORUS_FX_H
#define CHORUS_FX_H

#include "../Utils.h"
#include <algorithm>
#include <cmath>
#include <vector>

class ChorusFx {
public:
  ChorusFx(int maxDelay = 4096) {
    int pow2 = 1;
    while (pow2 < maxDelay)
      pow2 <<= 1;
    mBuffer.resize(pow2, 0.0f);
    mMask = pow2 - 1;
  }

  void setRate(float v) { mRate = v; }
  void setDepth(float v) { mDepth = v; }
  void setMix(float v) { mMix = v; }
  void setVoices(float v) {
    mVoices = std::clamp(1 + (int)(v * 6.0f), 1, 7); // 1 to 7 voices
  }

  void setParameters(float rate, float depth, float mix, int voices) {
    mRate = rate;
    mDepth = depth;
    mMix = mix;
    mVoices = std::clamp(voices, 1, 7);
  }

  void clear() {
    std::fill(mBuffer.begin(), mBuffer.end(), 0.0f);
    mWritePos = 0;
    mPhase = 0.0f;
    mHpState = 0.0f;
  }

  float processSample(float input, float sampleRate) {
    mPhase += mRate / sampleRate;
    if (mPhase >= 1.0f)
      mPhase -= floorf(mPhase);

    float wetSignal = 0.0f;
    const float phaseOffsetStep = 1.0f / (float)mVoices;
    const float srMs = sampleRate * 0.001f;
    const float depthMs = mDepth * 15.0f;

    for (int v = 0; v < mVoices; ++v) {
      float vPhase = mPhase + (v * phaseOffsetStep);
      float delaySamples =
          (25.0f + FastSine::get(vPhase) * depthMs) * srMs;
      wetSignal += getInterpolatedTap(delaySamples);
    }

    // Normalize wet signal
    wetSignal /= (float)mVoices;

    // Character: High Pass Wet Signal to remove muddiness
    mHpState += 0.05f * (wetSignal - mHpState);
    wetSignal = wetSignal - mHpState;

    // Character: Warmth (Saturation on Wet)
    wetSignal = fast_tanh(wetSignal * 1.5f);

    mBuffer[mWritePos] = input;
    mWritePos = (mWritePos + 1) & mMask;

    return fast_tanh(wetSignal) * mMix; // Wet Only for Parallel Mix
  }

  void processBlock(float *inOut, int numFrames, float sampleRate) {
    for (int i = 0; i < numFrames; ++i) {
      inOut[i] = processSample(inOut[i], sampleRate);
    }
  }

  float process(float input, float sampleRate) {
    return processSample(input, sampleRate);
  }

private:
  float getInterpolatedTap(float delaySamples) {
    float bufSize = (float)mBuffer.size();
    float maxDelay = bufSize - 2.0f;
    if (delaySamples < 0.0f)
      delaySamples = 0.0f;
    if (delaySamples > maxDelay)
      delaySamples = maxDelay;
    float readPos = (float)mWritePos - delaySamples;
    if (readPos < 0.0f)
      readPos += bufSize;
    int i1 = ((int)readPos) & mMask;
    int i2 = (i1 + 1) & mMask;
    float frac = readPos - (float)((int)readPos);

    return mBuffer[i1] * (1.0f - frac) + mBuffer[i2] * frac;
  }

  std::vector<float> mBuffer;
  int mMask = 4095;
  int mWritePos = 0;
  float mPhase = 0.0f;
  float mRate = 1.0f;
  float mDepth = 0.5f;
  float mMix = 0.5f;
  int mVoices = 3;
  float mHpState = 0.0f;
};

#endif // CHORUS_FX_H
