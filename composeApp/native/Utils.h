#ifndef UTILS_H
#define UTILS_H

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>

struct FastRng32 {
  uint32_t state = 0x12345678u;
  inline float nextFloat01() {
    uint32_t x = state;
    x ^= x << 13;
    x ^= x >> 17;
    x ^= x << 5;
    state = x ? x : 0x6d2b79f5u;
    return static_cast<float>(state >> 8) * 5.960464477539063e-8f; // [0, 1)
  }
  inline float nextBipolar() { return nextFloat01() * 2.0f - 1.0f; }
};

static inline float fast_tanh(float x) {
  // Ultra-fast smooth cubic saturator (C1 Continuous)
  // Reaches exactly 1.0 with 0 slope at x = 1.5, avoiding all thresholds
  if (x <= -1.5f) return -1.0f;
  if (x >= 1.5f) return 1.0f;
  return x * (1.0f - (x * x) / 6.75f);
}
// 4-point, 3rd-order Hermite Interpolation (Cubic)
static inline float cubicInterpolation(float y0, float y1, float y2, float y3,
                                       float mu) {
  float mu2 = mu * mu;
  float a0 = -0.5f * y0 + 1.5f * y1 - 1.5f * y2 + 0.5f * y3;
  float a1 = y0 - 2.5f * y1 + 2.0f * y2 - 0.5f * y3;
  float a2 = -0.5f * y0 + 0.5f * y2;
  float a3 = y1;
  return (a0 * mu * mu2) + (a1 * mu2) + (a2 * mu) + a3;
}

// Fast Sine Approximation using Look-Up Table
struct FastSine {
  static const int TABLE_SIZE = 2048;
  static const int MASK = TABLE_SIZE - 1;
  std::vector<float> table;

  FastSine() {
    table.resize(TABLE_SIZE +
                 1); // +1 for guard point (no wrapping needed for linear interp
                     // of last segment if we handle it)
    for (int i = 0; i < TABLE_SIZE; ++i) {
      table[i] = sinf((float)i * 2.0f * (float)M_PI / (float)TABLE_SIZE);
    }
    table[TABLE_SIZE] = 0.0f; // Wrap around for 2PI
  }

  // Input: Phase in radians
  // Uses linear interpolation
  inline float sin(float radians) {
    static const float factor = (float)TABLE_SIZE / (2.0f * (float)M_PI);

    float indexFloat = radians * factor;
    float indexFloor = std::floor(indexFloat);
    float frac = indexFloat - indexFloor;
    int indexInt = static_cast<int>(indexFloor) & MASK;
    int nextIndex = (indexInt + 1) & MASK;

    return table[indexInt] + frac * (table[nextIndex] - table[indexInt]);
  }

  // Direct lookup for normalized [0, 1) phase without radians conversion
  inline float sinUnit(float phase) {
    if (phase < 0.0f || phase >= 1.0f) {
      phase -= std::floor(phase);
    }
    float indexFloat = phase * (float)TABLE_SIZE;
    int indexInt = static_cast<int>(indexFloat) & MASK;
    float frac = indexFloat - std::floor(indexFloat);
    int nextIndex = (indexInt + 1) & MASK;
    return table[indexInt] + frac * (table[nextIndex] - table[indexInt]);
  }

  // Static instance access if preferred, but usually members have their own
  static FastSine &getInstance() {
    static FastSine instance;
    return instance;
  }

  // Static helper for 0..1 phase input
  static inline float get(float phase) {
    return getInstance().sinUnit(phase);
  }
};

// T-SVF (Zero-Delay Feedback State Variable Filter)
// Based on Andrew Simper's Trapezoidal integration method.
// Extremely stable even at high frequencies and high resonance.
class TSvf {
public:
  enum Type { LowPass, HighPass, BandPass, Notch, Peak };

  void setParams(float cutoff, float resonance, float sampleRate) {
    if (sampleRate <= 1.0f) sampleRate = 48000.0f;
    cutoff = std::clamp(cutoff, 10.0f, sampleRate * 0.45f);
    resonance = std::clamp(resonance, 0.1f, 20.0f);
    float f = tanf((float)M_PI * cutoff / sampleRate);
    float k = 1.0f / resonance;
    mA1 = 1.0f / (1.0f + f * (f + k));
    mA2 = f * mA1;
    mA3 = f * mA2;
    mF = f;
    mK = k;
  }

  float process(float input, Type type) {
    float v3 = input - mSvfZ2;
    float v1 = mA1 * mSvfZ1 + mA2 * v3;
    float v2 = mSvfZ2 + mA2 * mSvfZ1 + mA3 * v3;

    // Continuous saturation (Always-On)
    // Eliminates threshold discontinuities while keeping CPU load extremely low (branchless)
    v1 = fast_tanh(v1);
    v2 = fast_tanh(v2);

    mSvfZ1 = 2.0f * v1 - mSvfZ1;
    mSvfZ2 = 2.0f * v2 - mSvfZ2;

    // Denormal snapping (Use 1.0e-9f as a safe floor)
    if (std::abs(mSvfZ1) < 1.0e-9f)
      mSvfZ1 = 0.0f;
    if (std::abs(mSvfZ2) < 1.0e-9f)
      mSvfZ2 = 0.0f;

    switch (type) {
    case LowPass:
      return v2;
    case HighPass:
      return input - mK * v1 - v2;
    case BandPass:
      return v1;
    case Notch:
      return input - mK * v1;
    case Peak:
      return input - mK * v1 - 2.0f * v2;
    default:
      return v2;
    }
  }

private:
  float mSvfZ1 = 0.0f;
  float mSvfZ2 = 0.0f;
  float mA1 = 0.0f, mA2 = 0.0f, mA3 = 0.0f;
  float mF = 0.0f, mK = 0.0f;
};

#endif // UTILS_H
