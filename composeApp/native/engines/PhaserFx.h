#ifndef PHASER_FX_H
#define PHASER_FX_H

#include "../Utils.h"
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>

class PhaserFx {
public:
  void setRate(float v) { mRate = v; }
  void setDepth(float v) { mDepth = v; }
  void setFeedback(float v) { mFeedback = std::clamp(v, -0.95f, 0.95f); }
  void setMix(float v) { mMix = std::clamp(v, 0.0f, 1.0f); }
  void setIntensity(float v) { mFeedback = std::clamp(v * 0.95f, -0.95f, 0.95f); }

  void setParameters(float rate, float depth, float feedback) {
    mRate = rate;
    mDepth = depth;
    mFeedback = std::clamp(feedback, -0.95f, 0.95f);
  }

  void clear() {
    for (int i = 0; i < 4; ++i)
      mStageZ[i] = 0.0f;
    mLastOutput = 0.0f;
    mPhase = 0.0f;
    mControlCounter = 0;
  }

  float processSample(float input, float sampleRate) {
    if (!std::isfinite(input))
      input = 0.0f;

    mPhase += mRate / sampleRate;
    if (mPhase >= 1.0f)
      mPhase -= floorf(mPhase);

    if ((mControlCounter++ & 15u) == 0u || sampleRate != mLastSampleRate) {
      mLastSampleRate = sampleRate;
      float lfo = (FastSine::get(mPhase) + 1.0f) * 0.5f; // 0.0 to 1.0
      float freq = 200.0f + lfo * mDepth * 4000.0f;
      float alpha = tanf((float)M_PI * freq / sampleRate);
      mCachedA1 = (alpha - 1.0f) / (alpha + 1.0f);
    }

    float a1 = mCachedA1;
    float x = input + mFeedback * mLastOutput;

    for (int i = 0; i < 4; ++i) {
      float y = a1 * x + mStageZ[i];
      mStageZ[i] = x - a1 * y;
      x = y;
    }

    // Denormal protection & saturation inside feedback path
    if (std::abs(x) < 1.0e-15f)
      x = 0.0f;
    float sat = fast_tanh(x);
    if (!std::isfinite(sat)) {
      clear();
      sat = 0.0f;
    }
    mLastOutput = sat;
    return input * (1.0f - mMix) + sat * mMix; // Correct Dry/Wet Mix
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
  float mStageZ[4] = {0.0f, 0.0f, 0.0f, 0.0f};
  float mLastOutput = 0.0f;
  float mPhase = 0.0f;
  float mRate = 0.5f;
  float mDepth = 0.5f;
  float mFeedback = 0.5f;
  float mMix = 1.0f;
  float mCachedA1 = -0.9f;
  float mLastSampleRate = 0.0f;
  uint32_t mControlCounter = 0;
};

#endif // PHASER_FX_H
