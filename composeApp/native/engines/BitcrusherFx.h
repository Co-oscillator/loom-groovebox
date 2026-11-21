#ifndef BITCRUSHER_FX_H
#define BITCRUSHER_FX_H

#include <algorithm>
#include <cmath>
#include <cstdint>

class BitcrusherFx {
public:
  void setBits(float v) {
    // 0.0 -> 16 bits (transparency)
    // 1.0 -> 1 bit (max crush)
    mBits = std::clamp(16.0f - (v * 15.0f), 1.0f, 16.0f);
  }
  void setDownsample(float v) {
    mDownsample = std::clamp(1 + (int)(v * 31.0f), 1, 32); // 1x to 32x
  }
  void setRate(float v) { setDownsample(v); }
  void setMix(float v) { mMix = std::clamp(v, 0.0f, 1.0f); }

  float processSample(float input) {
    // Parameter Smoothing
    if (std::abs(mBits - mSmoothedBits) > 1e-4f) {
      mSmoothedBits += 0.01f * (mBits - mSmoothedBits);
      mQuantStep = powf(2.0f, mSmoothedBits - 1.0f);
    } else if (mSmoothedBits != mBits) {
      mSmoothedBits = mBits;
      mQuantStep = powf(2.0f, mSmoothedBits - 1.0f);
    }
    mSmoothedRate += 0.01f * (mDownsample - mSmoothedRate);

    // Sample rate reduction
    uint32_t effectiveRate =
        (mSmoothedRate >= 1.0f) ? static_cast<uint32_t>(mSmoothedRate) : 1u;

    if ((mCounter++ % effectiveRate) == 0u) {
      // Bit depth reduction (symmetric rounding)
      mLastOutput = roundf(input * mQuantStep) / mQuantStep;
    }

    // Output LPF (~12kHz at 48k) runs continuously across held samples too
    mLpfState += 0.6f * (mLastOutput - mLpfState);
    if (!std::isfinite(mLpfState))
      mLpfState = 0.0f;

    return mLpfState * mMix;
  }

  void processBlock(float *inOut, int numFrames) {
    for (int i = 0; i < numFrames; ++i) {
      inOut[i] = processSample(inOut[i]);
    }
  }

  float process(float input) {
    return processSample(input);
  }

private:
  float mBits = 8.0f;
  float mSmoothedBits = 8.0f;
  float mQuantStep = 128.0f; // 2^(8-1)
  int mDownsample = 4;
  float mSmoothedRate = 4.0f;
  uint32_t mCounter = 0;
  float mLastOutput = 0.0f;
  float mMix = 1.0f;
  float mLpfState = 0.0f;
};

#endif // BITCRUSHER_FX_H
