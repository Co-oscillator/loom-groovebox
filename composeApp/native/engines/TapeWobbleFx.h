#ifndef TAPE_WOBBLE_FX_H
#define TAPE_WOBBLE_FX_H

#include "../Utils.h"
#include <algorithm>
#include <cmath>
#include <vector>

class TapeWobbleFx {
public:
  TapeWobbleFx(int maxDelay = 2048) {
    int pow2 = 1;
    while (pow2 < maxDelay)
      pow2 <<= 1;
    mBufferL.resize(pow2, 0.0f);
    mBufferR.resize(pow2, 0.0f);
    mMask = pow2 - 1;
  }

  void setRate(float v) { mRate = v; }
  void setDepth(float v) { mDepth = v; }
  void setSaturation(float v) {
    mSaturation = v;
    float drive = 1.0f + mSaturation * 3.0f;
    mInvTanhDrive = 1.0f / std::max(0.001f, fast_tanh(drive));
  }
  void setMix(float v) { mMix = v; }

  void setParameters(float rate, float depth, float saturation, float mix) {
    mRate = rate;
    mDepth = depth;
    setSaturation(saturation);
    mMix = mix;
  }

  void clear() {
    std::fill(mBufferL.begin(), mBufferL.end(), 0.0f);
    std::fill(mBufferR.begin(), mBufferR.end(), 0.0f);
    mWritePos = 0;
    mPhase = 0.0f;
  }

  // Process stereo sample (linked wobble)
  void processSampleStereo(float inL, float inR, float &outL, float &outR,
                           float sampleRate) {
    // Shared modulation update (normalized [0, 1) cycles)
    mPhase += mRate / sampleRate;
    if (mPhase >= 1.0f) {
      mPhase -= floorf(mPhase);
      mRandomOffset = mRng.nextBipolar() * 0.03183f; // ~ +/- 0.2 rad
    }

    float mod = FastSine::get(mPhase + mRandomOffset);
    float targetDelay = (10.0f + mod * mDepth * 8.0f);
    // Smoother transition: 0.0005 (reduce crackle)
    mSmoothedDelay += 0.0005f * (targetDelay - mSmoothedDelay);
    float delaySamples = mSmoothedDelay * (sampleRate * 0.001f);

    float tapL = getInterpolatedTap(mBufferL, mWritePos, delaySamples);
    float tapR = getInterpolatedTap(mBufferR, mWritePos, delaySamples);

    if (mSaturation > 0.0f) {
      float drive = 1.0f + mSaturation * 3.0f;
      tapL = fast_tanh(tapL * drive) * mInvTanhDrive;
      tapR = fast_tanh(tapR * drive) * mInvTanhDrive;
    }

    mBufferL[mWritePos] = inL;
    mBufferR[mWritePos] = inR;
    mWritePos = (mWritePos + 1) & mMask;

    float wetL = inL * (1.0f - mMix) + tapL * mMix;
    float wetR = inR * (1.0f - mMix) + tapR * mMix;

    // Return delta (Wet - Dry) for additive mixer
    outL = wetL - inL;
    outR = wetR - inR;
  }

  void processStereo(float inL, float inR, float &outL, float &outR,
                     float sampleRate) {
    processSampleStereo(inL, inR, outL, outR, sampleRate);
  }

  // v3.1 Block processing
  void processBlockStereo(float *inOutL, float *inOutR, int numFrames,
                          float sampleRate) {
    for (int i = 0; i < numFrames; ++i) {
      float outL = 0.0f, outR = 0.0f;
      processSampleStereo(inOutL[i], inOutR[i], outL, outR, sampleRate);
      inOutL[i] = outL;
      inOutR[i] = outR;
    }
  }

  // Mono fallback (unused but kept for API compat if needed)
  float process(float input, float sampleRate) { return 0.0f; }

private:
  float getInterpolatedTap(const std::vector<float> &buffer, int writePos,
                           float delaySamples) {
    float bufSize = (float)buffer.size();
    float maxDelay = bufSize - 2.0f;
    if (delaySamples < 0.0f)
      delaySamples = 0.0f;
    if (delaySamples > maxDelay)
      delaySamples = maxDelay;
    float readPos = (float)writePos - delaySamples;
    if (readPos < 0.0f)
      readPos += bufSize;

    int i1 = ((int)readPos) & mMask;
    int i2 = (i1 + 1) & mMask;
    float frac = readPos - (float)((int)readPos);
    return buffer[i1] * (1.0f - frac) + buffer[i2] * frac;
  }

  std::vector<float> mBufferL;
  std::vector<float> mBufferR;
  int mMask = 2047;
  int mWritePos = 0;
  float mPhase = 0.0f;
  float mRate = 0.5f;
  float mDepth = 0.5f;
  float mSaturation = 0.0f;
  float mInvTanhDrive = 1.0f / 0.761594f;
  float mMix = 0.5f;
  float mSmoothedDelay = 10.0f;
  float mRandomOffset = 0.0f;
  FastRng32 mRng;
};

#endif // TAPE_WOBBLE_FX_H
