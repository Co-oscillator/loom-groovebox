#ifndef COMPRESSOR_FX_H
#define COMPRESSOR_FX_H

#include "../Utils.h"
#include <algorithm>
#include <cmath>

class CompressorFx {
public:
  void setThreshold(float dB) {
    mThreshold = powf(10.0f, dB / 20.0f);
    mThreshDb = dB;
  }
  void setRatio(float ratio) { mRatio = std::max(1.0f, ratio); }
  void setAttack(float ms) {
    mAttackRate = ms > 0 ? 1.0f - expf(-1.0f / (ms * 0.001f * 44100.0f)) : 1.0f;
  }
  void setRelease(float ms) {
    mReleaseRate =
        ms > 0 ? 1.0f - expf(-1.0f / (ms * 0.001f * 44100.0f)) : 1.0f;
  }
  void setMakeup(float dB) { mMakeup = powf(10.0f, dB / 20.0f); }

  float computeGain(float sidechain) {
    float absSide = std::abs(sidechain);

    if (absSide > mEnvelope) {
      mEnvelope += mAttackRate * (absSide - mEnvelope);
    } else {
      mEnvelope += mReleaseRate * (absSide - mEnvelope);
    }

    if (!std::isfinite(mEnvelope))
      mEnvelope = 0.0f;

    float gain = 1.0f;
    if (mEnvelope > 0.0001f && mThreshold > 0.0f) {
      float detDb = 20.0f * log10f(mEnvelope);
      float overDb = detDb - mThreshDb;

      // Soft Knee (3dB knee)
      const float knee = 3.0f;
      if (overDb > -knee) {
        if (overDb < knee) {
          overDb = (overDb + knee) * (overDb + knee) / (4.0f * knee);
        }
        float reductionDb = overDb * (1.0f - 1.0f / mRatio);
        gain = powf(10.0f, -reductionDb / 20.0f);
      }
    }

    if (!std::isfinite(gain))
      gain = 1.0f;
    return gain;
  }

  float processSample(float input, float sidechain) {
    float gain = computeGain(sidechain);
    return fast_tanh(input * gain * mMakeup);
  }

  void processBlock(float *inOut, const float *sidechain, int numFrames) {
    for (int i = 0; i < numFrames; ++i) {
      inOut[i] = processSample(inOut[i], sidechain[i]);
    }
  }

  void processBlockStereo(float *inOutL, float *inOutR, const float *sidechain,
                          int numFrames) {
    for (int i = 0; i < numFrames; ++i) {
      float scale = computeGain(sidechain[i]) * mMakeup;
      inOutL[i] = fast_tanh(inOutL[i] * scale);
      inOutR[i] = fast_tanh(inOutR[i] * scale);
    }
  }

  float process(float input, float sidechain) {
    return processSample(input, sidechain);
  }

private:
  float mThreshold = 0.5f;
  float mThreshDb = -6.0206f;
  float mRatio = 4.0f;
  float mAttackRate = 0.01f;
  float mReleaseRate = 0.001f;
  float mMakeup = 1.0f;
  float mEnvelope = 0.0f;
};

#endif // COMPRESSOR_FX_H
