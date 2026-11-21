#ifndef ANALOG_DRUM_ENGINE_H
#define ANALOG_DRUM_ENGINE_H

#include "../Utils.h"
#include <algorithm>
#include <cmath>
#include <cstdint>

// Simple, fast, thread-safe pseudo-random generator
struct FastNoise {
  uint32_t seed = 22222;
  float next() {
    seed = (seed * 196314165 + 907633515);
    return ((int32_t)seed) * 4.6566128737e-10f;
  }
};

class AnalogDrumEngine {
public:
  enum class DrumType {
    Kick = 0,
    Snare = 1,
    Clap = 2,
    HiHatClosed = 3,
    HiHatOpen = 4,
    Cymbal = 5,
    Perc = 6,
    Noise = 7
  };

  AnalogDrumEngine() {
    setSampleRate(48000.0f);
    resetToDefaults();
  }

  void resetToDefaults() {
    setParams(0, 0.5f, 0.3f, 0.2f, 0.8f, 0.0f); // Kick
    setParams(1, 0.2f, 0.5f, 0.5f, 0.7f, 0.0f); // Snare
    setParams(2, 0.3f, 0.5f, 0.5f, 0.5f, 0.2f); // Clap
    setParams(3, 0.1f, 0.8f, 0.5f, 0.0f, 0.1f); // CH
    setParams(4, 0.4f, 0.8f, 0.5f, 0.0f, 0.1f); // OH
    setParams(5, 0.8f, 0.7f, 0.5f, 0.0f, 0.6f); // Cymbal
    setParams(6, 0.1f, 0.5f, 0.8f, 0.5f, 0.0f); // Perc
    setParams(7, 0.3f, 0.9f, 0.5f, 0.2f, 0.8f); // Noise
  }

private:
  struct AnalogVoice {
    DrumType type = DrumType::Kick;
    bool active = false;
    float sampleRate = 48000.0f;
    FastNoise rng;

    // Current State
    float phase = 0.0f;
    float currentFreq = 0.0f;
    float env = 0.0f;

    // Hat Oscillators
    float hatPhases[6] = {0};

    // Filter State
    float filterState = 0.0f;
    float attackPhase = 0.0f;

    // Clap State
    float clapTimer = 0.0f;
    int clapStage = 0;
    float clapEnv = 0.0f;

    // Settings
    float baseFreq = 50.0f;
    float decay = 0.5f;
    float tone = 0.5f;   // Brightness/Filter
    float paramA = 0.5f; // "Punch" or "Snappy"
    float paramB = 0.0f; // "Metal"
    float gain = 0.65f;

    float velocity = 0.0f;

    void trigger(float vel) {
      active = true;
      velocity = vel;
      env = 1.0f;
      phase = 0.0f;
      clapTimer = 0.0f;
      clapStage = 0;
      clapEnv = 0.0f;
      filterState = 0.0f;
      attackPhase = 0.0f;
      currentFreq = baseFreq;

      if (type == DrumType::Cymbal && paramA > 0.01f) {
        env = 0.0f;
        attackPhase = 1.0f;
      }

      if (type == DrumType::Kick) {
        float punchAmt = 2.0f + (paramA * 6.0f);
        currentFreq = baseFreq * punchAmt;
      }
    }

    float render() {
      if (!active)
        return 0.0f;

      float out = 0.0f;
      float dt = 1.0f / sampleRate;

      switch (type) {
      case DrumType::Kick: {
        env -= dt / decay;
        if (env <= 0.0f) {
          active = false;
          return 0.0f;
        }
        currentFreq +=
            (baseFreq - currentFreq) * (0.002f + (1.0f - tone) * 0.005f);
        phase += currentFreq * dt;
        if (phase > 1.0f)
          phase -= 1.0f;

        float sine = FastSine::getInstance().sin(phase * 6.28318f);
        if (tone > 0.5f) {
          float x = sine * 1.4f;
          if (x > 1.0f)
            x = 1.0f - expf(1.0f - x);
          else if (x < -1.0f)
            x = -1.0f + expf(1.0f + x);
          float x2 = x * x;
          sine = x * (27.0f + x2) / (27.0f + 9.0f * x2);
        }
        out = sine * env;
        break;
      }

      case DrumType::Snare: {
        float envTone = std::max(0.0f, env - dt / (decay * 0.4f));
        env -= dt / decay;
        if (env <= 0.0f) {
          active = false;
          return 0.0f;
        }
        phase += baseFreq * dt;
        float shell = std::sin(phase * 6.28318f) * envTone;
        float noise = rng.next();
        float hpCoeff = 0.1f + (tone * 0.6f);
        filterState += (noise - filterState) * hpCoeff;
        float wires = (noise - filterState) * env;
        out = (shell * (1.0f - paramA * 0.5f)) + (wires * (0.2f + paramA));
        break;
      }

      case DrumType::Clap: {
        clapTimer -= dt;
        if (clapStage < 4) {
          if (clapTimer <= 0) {
            clapEnv = 1.0f;
            float spreadTime = 0.005f + (paramA * 0.025f);
            clapTimer = spreadTime + rng.next() * 0.005f;
            clapStage++;
          }
        }
        clapEnv -= dt / (0.01f + decay * 0.1f);
        if (clapEnv < 0.0f)
          clapEnv = 0.0f;
        env -= dt / decay;
        if (env <= 0.0f && clapStage >= 4) {
          active = false;
          return 0.0f;
        }
        float noise = rng.next();
        filterState += (noise - filterState) * (0.4f + tone * 0.4f);
        return (noise - filterState) * clapEnv * velocity * 0.8f;
      }

      case DrumType::HiHatClosed:
      case DrumType::HiHatOpen: {
        env -= dt / decay;
        if (env <= 0.0f) {
          active = false;
          return 0.0f;
        }
        float spread = 1.0f + (paramB * 0.3f);
        // Tuned Base from v.baseFreq
        float freqs[6] = {baseFreq,
                          baseFreq * 1.5f * spread,
                          baseFreq * 1.63f,
                          baseFreq * 1.86f * spread,
                          baseFreq * 2.16f * spread,
                          baseFreq * 2.66f};
        float cluster = 0.0f;
        for (int i = 0; i < 6; ++i) {
          hatPhases[i] += freqs[i] * dt;
          if (hatPhases[i] > 1.0f)
            hatPhases[i] -= 1.0f;
          cluster += (hatPhases[i] > 0.5f) ? 1.0f : -1.0f;
        }
        float hpFreq = 0.25f + (tone * 0.7f);
        filterState += (cluster - filterState) * hpFreq;
        return (cluster - filterState) * env * 0.3f * velocity;
      }

      case DrumType::Cymbal: {
        if (attackPhase > 0.0f) {
          env += dt / (0.01f + paramA * 0.5f);
          if (env >= 1.0f) {
            env = 1.0f;
            attackPhase = 0.0f;
          }
        } else {
          env -= dt / decay;
        }

        if (env <= 0.0f) {
          active = false;
          return 0.0f;
        }
        float spread = 1.0f + (paramB * 0.4f);
        // Tuned Base from v.baseFreq
        float freqs[6] = {baseFreq,
                          baseFreq * 1.5f * spread,
                          baseFreq * 1.63f,
                          baseFreq * 1.86f * spread,
                          baseFreq * 2.16f * spread,
                          baseFreq * 2.66f};
        float cluster = 0.0f;
        for (int i = 0; i < 6; ++i) {
          hatPhases[i] += freqs[i] * dt;
          if (hatPhases[i] > 1.0f)
            hatPhases[i] -= 1.0f;
          cluster += (hatPhases[i] > 0.5f) ? 1.0f : -1.0f;
        }
        float hpFreq = 0.05f + (tone * 0.4f);
        filterState += (cluster - filterState) * hpFreq;
        return (cluster - filterState) * env * 0.4f * velocity;
      }

      case DrumType::Perc: {
        env -= dt / decay;
        if (env <= 0.0f) {
          active = false;
          return 0.0f;
        }
        phase += baseFreq * dt;
        float sine = std::sin(phase * 6.28318f);
        return sine * env * 0.8f * velocity;
      }

      case DrumType::Noise: {
        env -= dt / decay;
        if (env <= 0.0f) {
          active = false;
          return 0.0f;
        }
        float noise = rng.next();
        float lpFreq = 0.1f + (tone * 0.8f);
        filterState += (noise - filterState) * lpFreq;
        return filterState * env * 0.7f * velocity;
      }
      } // Switch
      return out * velocity * gain;
    }
  };

  AnalogVoice mVoices[8];
  float mLastRenders[8] = {0.0f};

public:
  void setSampleRate(float sr) {
    for (auto &v : mVoices)
      v.sampleRate = sr;
  }

  void allNotesOff() {
    for (auto &v : mVoices) {
      v.active = false;
      v.env = 0.0f;
    }
  }

  void setParameter(int drumIdx, int paramId, float value) {
    if (drumIdx < 0 || drumIdx >= 8)
      return;
    value = std::clamp(value, 0.0f, 1.0f);
    AnalogVoice &v = mVoices[drumIdx];

    switch (paramId) {
    case 0:
      v.decay = 0.05f + (value * 1.5f);
      break;
    case 1:
      v.tone = value;
      break;
    case 2: // Tune
      if (v.type == DrumType::Kick)
        v.baseFreq = 30.0f + (value * 60.0f);
      else if (v.type == DrumType::Snare)
        v.baseFreq = 120.0f + (value * 180.0f);
      else if (v.type == DrumType::Perc)
        v.baseFreq = 200.0f + (value * 600.0f);
      else if (v.type == DrumType::HiHatClosed || v.type == DrumType::HiHatOpen)
        v.baseFreq = 200.0f + (value * 800.0f);
      else if (v.type == DrumType::Cymbal)
        v.baseFreq = 100.0f + (value * 400.0f);
      else
        v.baseFreq = 100.0f + (value * 400.0f);
      break;
    case 3:
      v.paramA = value;
      break;
    case 4:
      v.paramB = value;
      break;
    case 5:
      v.gain = value;
      break;
    }
  }

  void triggerNote(int note, int velocity) {
    int idx = -1;
    switch (note) {
    case 36:
    case 35:
      idx = 0;
      break; // Kick
    case 38:
    case 40:
      idx = 1;
      break; // Snare
    case 39:
      idx = 2;
      break; // Clap
    case 42:
      idx = 3;
      break; // CH
    case 46:
      idx = 4;
      break; // OH
    case 49:
      idx = 5;
      break; // Cymbal (Crash)
    case 51:
      idx = 5;
      break; // Cymbal (Ride)
    default:
      if (note >= 0 && note < 8)
        idx = note;
      else if (note >= 60 && note < 68)
        idx = note - 60;
      break;
    }
    if (idx != -1)
      mVoices[idx].trigger(velocity / 127.0f);
  }

  void releaseNote(int note) {}

  float render() {
    float out = 0.0f;
    for (int i = 0; i < 8; ++i) {
      if (mVoices[i].active) {
        mLastRenders[i] = mVoices[i].render();
        out += mLastRenders[i];
      } else {
        mLastRenders[i] = 0.0f;
      }
    }
    return std::tanh(out * 0.9f);
  }

  // v3.2.5: Brutally Optimized Block Rendering with Algorithm Hoisting
  void render(float *outL, float *outR, int numFrames) {
    if (!isActive()) return;

    float dt = 1.0f / mVoices[0].sampleRate;

    for (int i = 0; i < 8; ++i) {
      AnalogVoice &v = mVoices[i];
      if (!v.active) continue;

      const float vGain = v.gain;
      const float vVel = v.velocity;
      const float vDecay = v.decay;
      const float vTone = v.tone;
      const float vParamA = v.paramA;
      const float vParamB = v.paramB;
      const float vBaseFreq = v.baseFreq;

      // Type-specific hoisted loops
      switch (v.type) {
      case DrumType::Kick:
        for (int f = 0; f < numFrames; ++f) {
            v.env -= dt / vDecay;
            if (v.env <= 0.0f) { v.active = false; break; }
            v.currentFreq += (vBaseFreq - v.currentFreq) * (0.002f + (1.0f - vTone) * 0.005f);
            v.phase += v.currentFreq * dt;
            if (v.phase > 1.0f) v.phase -= 1.0f;
            float sine = FastSine::get(v.phase);
            if (vTone > 0.5f) {
                sine = fast_tanh(sine * 1.5f);
            }
            float out = sine * v.env * vGain * vVel;
            outL[f] += out; outR[f] += out;
        }
        break;

      case DrumType::Snare:
        for (int f = 0; f < numFrames; ++f) {
            float envTone = std::max(0.0f, v.env - dt / (vDecay * 0.4f));
            v.env -= dt / vDecay;
            if (v.env <= 0.0f) { v.active = false; break; }
            v.phase += vBaseFreq * dt;
            if (v.phase > 1.0f) v.phase -= 1.0f;
            float shell = FastSine::get(v.phase) * envTone;
            float noise = v.rng.next();
            float hpCoeff = 0.1f + (vTone * 0.6f);
            v.filterState += (noise - v.filterState) * hpCoeff;
            float wires = (noise - v.filterState) * v.env;
            float out = ((shell * (1.0f - vParamA * 0.5f)) + (wires * (0.2f + vParamA))) * vGain * vVel;
            outL[f] += out; outR[f] += out;
        }
        break;

      case DrumType::Clap:
        for (int f = 0; f < numFrames; ++f) {
            v.clapTimer -= dt;
            if (v.clapStage < 4 && v.clapTimer <= 0) {
                v.clapEnv = 1.0f;
                v.clapTimer = (0.005f + vParamA * 0.025f) + v.rng.next() * 0.005f;
                v.clapStage++;
            }
            v.clapEnv -= dt / (0.01f + vDecay * 0.1f);
            if (v.clapEnv < 0.0f) v.clapEnv = 0.0f;
            v.env -= dt / vDecay;
            if (v.env <= 0.0f && v.clapStage >= 4) { v.active = false; break; }
            float noise = v.rng.next();
            v.filterState += (noise - v.filterState) * (0.4f + vTone * 0.4f);
            float out = (noise - v.filterState) * v.clapEnv * vVel * vGain * 0.8f;
            outL[f] += out; outR[f] += out;
        }
        break;

      case DrumType::HiHatClosed:
      case DrumType::HiHatOpen:
      case DrumType::Cymbal: {
        float spread = (v.type == DrumType::Cymbal) ? (1.0f + vParamB * 0.4f) : (1.0f + vParamB * 0.3f);
        float hpFreq = (v.type == DrumType::Cymbal) ? (0.05f + vTone * 0.4f) : (0.25f + vTone * 0.7f);
        float gainScale = (v.type == DrumType::Cymbal) ? 0.4f : 0.3f;
        float freqs[6] = {vBaseFreq, vBaseFreq * 1.5f * spread, vBaseFreq * 1.63f, vBaseFreq * 1.86f * spread, vBaseFreq * 2.16f * spread, vBaseFreq * 2.66f};

        for (int f = 0; f < numFrames; ++f) {
            if (v.type == DrumType::Cymbal && v.attackPhase > 0.0f) {
                v.env += dt / (0.01f + vParamA * 0.5f);
                if (v.env >= 1.0f) { v.env = 1.0f; v.attackPhase = 0.0f; }
            } else {
                v.env -= dt / vDecay;
            }
            if (v.env <= 0.0f) { v.active = false; break; }

            float cluster = 0.0f;
            for (int j = 0; j < 6; ++j) {
                v.hatPhases[j] += freqs[j] * dt;
                if (v.hatPhases[j] > 1.0f) v.hatPhases[j] -= 1.0f;
                cluster += (v.hatPhases[j] > 0.5f) ? 1.0f : -1.0f;
            }
            v.filterState += (cluster - v.filterState) * hpFreq;
            float out = (cluster - v.filterState) * v.env * gainScale * vVel * vGain;
            outL[f] += out; outR[f] += out;
        }
        break;
      }

      case DrumType::Perc:
        for (int f = 0; f < numFrames; ++f) {
            v.env -= dt / vDecay;
            if (v.env <= 0.0f) { v.active = false; break; }
            v.phase += vBaseFreq * dt;
            if (v.phase > 1.0f) v.phase -= 1.0f;
            float out = FastSine::get(v.phase) * v.env * 0.8f * vVel * vGain;
            outL[f] += out; outR[f] += out;
        }
        break;

      case DrumType::Noise:
        for (int f = 0; f < numFrames; ++f) {
            v.env -= dt / vDecay;
            if (v.env <= 0.0f) { v.active = false; break; }
            float noise = v.rng.next();
            v.filterState += (noise - v.filterState) * (0.1f + vTone * 0.8f);
            float out = v.filterState * v.env * 0.7f * vVel * vGain;
            outL[f] += out; outR[f] += out;
        }
        break;
      }
    }
    
    // Master Saturation (Drum Bus)
    for (int f = 0; f < numFrames; ++f) {
        outL[f] = fast_tanh(outL[f] * 0.9f);
        outR[f] = fast_tanh(outR[f] * 0.9f);
    }
  }

  bool isActive() const {
    for (const auto &v : mVoices)
      if (v.active)
        return true;
    return false;
  }

  float getEnvelopeValue() const {
    float maxEnv = 0.0f;
    for (int i = 0; i < 8; ++i) {
      if (mVoices[i].active) {
        maxEnv = std::max(maxEnv, mVoices[i].env);
      }
    }
    return maxEnv;
  }

  float getVoiceOutput(int index) {
    if (index >= 0 && index < 8)
      return mLastRenders[index];
    return 0.0f;
  }

  void setParams(int idx, float dec, float tone, float tune, float pA,
                 float pB) {
    if (idx < 0 || idx >= 8)
      return;
    // Map extended indices to existing DSP types
    if (idx == 5)
      mVoices[idx].type = DrumType::Cymbal;
    else if (idx == 6)
      mVoices[idx].type = DrumType::Perc;
    else if (idx == 7)
      mVoices[idx].type = DrumType::Noise;
    else
      mVoices[idx].type = (DrumType)idx;

    setParameter(idx, 0, dec);
    setParameter(idx, 1, tone);
    setParameter(idx, 2, tune);
    setParameter(idx, 3, pA);
    setParameter(idx, 4, pB);
  }
};

#endif // ANALOG_DRUM_ENGINE_H
