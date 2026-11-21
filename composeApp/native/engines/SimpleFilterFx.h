#ifndef SIMPLE_FILTER_FX_H
#define SIMPLE_FILTER_FX_H

#include <algorithm>
#include <cmath>

class SimpleFilterFx {
public:
  enum Mode { LP = 0, HP = 1, BP = 2 };

  SimpleFilterFx() {}

  void setCutoff(float cutoff) {
    // Map 0..1 to 20Hz..20kHz exponential
    // f = 20 * (1000^val)
    float targetFreq = 20.0f * std::pow(1000.0f, cutoff);
    mTargetCutoff = std::max(20.0f, std::min(targetFreq, 20000.0f));
  }

  void setResonance(float res) {
    // Map 0..1 to Q 0.707..10.0
    float targetQ = 0.707f + res * 9.3f;
    mTargetResonance = std::max(0.707f, std::min(targetQ, 10.0f));
  }

  void setMode(float mode) {
    int m = static_cast<int>(mode);
    if (m >= 0 && m <= 2) {
      mMode = static_cast<Mode>(m);
    }
  }

  void snap() {
    mCutoff = mTargetCutoff;
    mResonance = mTargetResonance;
    mDirty = true;
  }

  void setMix(float mix) { mMix = mix; }

  // Process mono sample
  float process(float input, float sampleRate) {
    if (!std::isfinite(input))
      input = 0.0f;
    // Force Mix to 1.0 to ensure filtering (Passthrough Fix)
    mMix = 1.0f;

    if (sampleRate <= 0.0f)
      return input;

    // Smooth & update filter coefficients when changing or every 16 samples
    const bool smoothing = (std::abs(mTargetCutoff - mCutoff) > 0.05f) ||
                           (std::abs(mTargetResonance - mResonance) > 1e-4f);
    if (smoothing || mDirty || sampleRate != mLastSampleRate ||
        (mControlCounter & 15u) == 0u) {
      if (smoothing) {
        mCutoff += 0.002f * (mTargetCutoff - mCutoff);
        mResonance += 0.002f * (mTargetResonance - mResonance);
      } else {
        mCutoff = mTargetCutoff;
        mResonance = mTargetResonance;
      }
      updateCoeffs(sampleRate);
    }
    ++mControlCounter;

    return processCore(input);
  }

  void processBlock(float *inOut, int numFrames, float sampleRate) {
    if (sampleRate <= 0.0f || numFrames <= 0)
      return;
    mMix = 1.0f;

    for (int i = 0; i < numFrames; ++i) {
      float input = inOut[i];
      if (!std::isfinite(input))
        input = 0.0f;

      const bool smoothing = (std::abs(mTargetCutoff - mCutoff) > 0.05f) ||
                             (std::abs(mTargetResonance - mResonance) > 1e-4f);
      if (smoothing) {
        mCutoff += 0.002f * (mTargetCutoff - mCutoff);
        mResonance += 0.002f * (mTargetResonance - mResonance);
        if ((i & 15) == 0 || i == 0)
          updateCoeffs(sampleRate);
      } else if (mDirty || sampleRate != mLastSampleRate) {
        mCutoff = mTargetCutoff;
        mResonance = mTargetResonance;
        updateCoeffs(sampleRate);
      }

      inOut[i] = processCore(input);
    }
    mControlCounter += (uint32_t)numFrames;
  }

  void clear() {
    mState1 = 0.0f;
    mState2 = 0.0f;
    mDirty = true;
  }

private:
  void updateCoeffs(float sampleRate) {
    float f_clipped = std::max(20.0f, std::min(mCutoff, sampleRate / 6.0f));
    mG = std::tan((float)M_PI * f_clipped / sampleRate);
    mQ = 1.0f / std::max(0.1f, mResonance);
    mD = 1.0f / (1.0f + mG * (mG + mQ));
    mCompensation = 1.0f / (1.0f + (mResonance - 0.707f) * 0.35f);
    mLastSampleRate = sampleRate;
    mDirty = false;
  }

  inline float processCore(float input) {
    float hp = (input - (mQ + mG) * mState1 - mState2) * mD;
    float bp = mG * hp + mState1;
    mState1 = mG * hp + bp;
    float lp = mG * bp + mState2;
    mState2 = mG * bp + lp;

    float wet = lp;
    if (mMode == HP)
      wet = hp;
    else if (mMode == BP)
      wet = bp;

    float out = wet * mCompensation;
    if (!std::isfinite(out)) {
      mState1 = 0.0f;
      mState2 = 0.0f;
      out = 0.0f;
    }
    return out;
  }

  float mCutoff = 200.0f; // Lower default for audible filtering
  float mTargetCutoff = 200.0f;
  float mResonance = 0.707f;
  float mTargetResonance = 0.707f;
  float mMix =
      1.0f; // Full wet - routing via SEND controls whether audio reaches filter
  Mode mMode = LP;

  // Cached TPT coefficients
  float mG = 0.01f;
  float mQ = 1.414f;
  float mD = 0.98f;
  float mCompensation = 1.0f;
  float mLastSampleRate = 0.0f;
  uint32_t mControlCounter = 0;
  bool mDirty = true;

  // Filter State (TPT form)
  float mState1 = 0.0f;
  float mState2 = 0.0f;
};

#endif // SIMPLE_FILTER_FX_H
