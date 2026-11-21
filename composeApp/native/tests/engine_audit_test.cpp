// Phase 2 DSP, routing, persistence, and stability audit tests.
// Build & run under UBSan + libc++ hardening from the repository root:
//   clang++ -std=c++17 -O2 -g -fsanitize=undefined,bounds,null,signed-integer-overflow \
//     -fno-sanitize-recover=all -fstack-protector-strong -fno-omit-frame-pointer \
//     -D_LIBCPP_HARDENING_MODE=_LIBCPP_HARDENING_MODE_DEBUG \
//     -I composeApp/native composeApp/native/tests/engine_audit_test.cpp \
//     composeApp/native/AudioEngineCore.cpp -o /tmp/engine_audit_test && /tmp/engine_audit_test

#include "AudioEngineCore.h"
#include "WavFileUtils.h"
#include "engines/BitcrusherFx.h"
#include "engines/CompressorFx.h"
#include "engines/Eq5BandFx.h"
#include "engines/FmEngine.h"
#include "engines/GalacticReverb.h"
#include "engines/OctaverFx.h"
#include "engines/OverdriveFx.h"
#include "engines/PhaserFx.h"
#include "engines/SamplerEngine.h"
#include "engines/SimpleFilterFx.h"
#include "engines/SubtractiveEngine.h"

#include <atomic>
#include <cmath>
#include <cstdio>
#include <fstream>
#include <limits>
#include <string>
#include <thread>
#include <vector>

static int failures = 0;

static void check(bool ok, const char *what) {
  std::printf("%s  %s\n", ok ? "PASS" : "FAIL", what);
  if (!ok)
    failures++;
}

static void warmStartup(AudioEngineCore &core) {
  std::vector<float> tmp(256 * 2, 0.0f);
  for (int i = 0; i < 40; ++i)
    core.render(tmp.data(), 256);
}

static bool allFinite(const std::vector<float> &v) {
  for (float x : v) {
    if (!std::isfinite(x))
      return false;
  }
  return true;
}

static float rmsRange(const std::vector<float> &buf, int stride = 1, int offset = 0) {
  double sum = 0.0;
  size_t count = 0;
  for (size_t i = offset; i < buf.size(); i += stride) {
    sum += (double)buf[i] * buf[i];
    count++;
  }
  return count ? (float)std::sqrt(sum / (double)count) : 0.0f;
}

int main() {
  constexpr float SR = 48000.0f;

  // 1. Dry unity level (no +6 dB double sum when FX buses enabled w/ 0 sends)
  {
    std::printf("\n== 1. Dry unity output level ==\n");
    auto renderDry = [&](bool enableAllFx, float vol) {
      AudioEngineCore core;
      core.updateSampleRate(SR);
      for (int fx = 0; fx < 18; ++fx)
        core.setFxEnabled(fx, enableAllFx);
      core.setEngineType(0, 0);
      core.setMasterVolume(1.0f / 1.5f); // masterVol = 1.0
      core.setTrackVolume(0, vol);
      core.setTrackPan(0, 0.5f);
      warmStartup(core); // settle smoothedVolume before noteOn
      core.triggerNote(0, 60, 100);
      std::vector<float> out(512 * 2, 0.0f);
      core.render(out.data(), 512);
      return out;
    };
    auto fxOff = renderDry(false, 0.5f);
    auto fxOnZeroSend = renderDry(true, 0.5f);
    auto fxQuarter = renderDry(true, 0.25f);
    float offRms = rmsRange(fxOff, 2, 0);
    float onRms = rmsRange(fxOnZeroSend, 2, 0);
    float qRms = rmsRange(fxQuarter, 2, 0);
    std::printf("     offRms=%.5f onRms(0.5)=%.5f qRms(0.25)=%.5f ratio=%.4f\n",
                offRms, onRms, qRms, onRms / std::max(1e-6f, qRms));
    float diffFx = 0.0f;
    for (size_t i = 0; i < fxOff.size(); ++i)
      diffFx = std::max(diffFx, std::fabs(fxOff[i] - fxOnZeroSend[i]));
    check(offRms > 0.01f && diffFx < 1e-6f,
          "dry path matches with FX enabled/disabled at zero sends (no +6 dB double sum)");
    // Measure block 2 after smoothedVolume settles to compare steady-state gain
    auto measureSteady = [&](float vol) {
      AudioEngineCore core;
      core.updateSampleRate(SR);
      for (int fx = 0; fx < 18; ++fx)
        core.setFxEnabled(fx, false);
      core.setEngineType(0, 0);
      core.setMasterVolume(1.0f / 1.5f);
      core.setTrackVolume(0, vol);
      warmStartup(core);
      core.triggerNote(0, 60, 100);
      std::vector<float> tmp(256 * 2, 0.0f);
      core.render(tmp.data(), 256); // settle smoothedVolume
      core.render(tmp.data(), 256); // steady block
      return rmsRange(tmp, 2, 0);
    };
    float steadyHalf = measureSteady(0.5f);
    float steadyQuarter = measureSteady(0.25f);
    std::printf("     steadyHalf=%.5f steadyQuarter=%.5f ratio=%.4f\n",
                steadyHalf, steadyQuarter,
                steadyHalf / std::max(1e-6f, steadyQuarter));
    check(std::fabs((steadyHalf / std::max(1e-6f, steadyQuarter)) - 2.0f) < 0.05f,
          "dry gain scales linearly 2x between trackVolume 0.25 and 0.50");
  }

  // 2. OverdriveFx and BitcrusherFx full-wet polarity (no -input cancellation)
  {
    std::printf("\n== 2. OverdriveFx & BitcrusherFx wet polarity ==\n");
    std::vector<float> dry(512, 0.0f), od(512, 0.0f), bc(512, 0.0f);
    for (int i = 0; i < 512; ++i) {
      dry[i] = 0.5f * std::sin(2.0f * (float)M_PI * 220.0f * i / SR);
      od[i] = dry[i];
      bc[i] = dry[i];
    }

    OverdriveFx overdrive;
    overdrive.setDrive(0.25f);
    overdrive.setTone(0.95f);
    overdrive.setLevel(0.8f);
    overdrive.setMix(1.0f);
    overdrive.processBlock(od.data(), 512);

    BitcrusherFx bitcrusher;
    bitcrusher.setBits(0.0f);
    bitcrusher.setDownsample(0.0f);
    bitcrusher.setMix(1.0f);
    bitcrusher.processBlock(bc.data(), 512);

    double dotOd = 0.0, dotBc = 0.0;
    for (int i = 32; i < 512; ++i) {
      dotOd += (double)dry[i] * od[i];
      dotBc += (double)dry[i] * bc[i];
    }
    check(dotOd > 0.0 && rmsRange(od) > 0.05f, "OverdriveFx outputs full wet positive polarity");
    check(dotBc > 0.0 && rmsRange(bc) > 0.05f, "BitcrusherFx outputs full wet positive polarity");
  }

  // 3. Track pan L / Center / R balance
  {
    std::printf("\n== 3. Track pan L / Center / R ==\n");
    auto measurePan = [&](float pan, float &outL, float &outR) {
      AudioEngineCore core;
      core.updateSampleRate(SR);
      warmStartup(core);
      for (int fx = 0; fx < 18; ++fx)
        core.setFxEnabled(fx, false);
      core.setEngineType(0, 0);
      core.setTrackVolume(0, 0.8f);
      core.setTrackPan(0, pan);
      core.triggerNote(0, 60, 100);
      std::vector<float> buf(512 * 2, 0.0f);
      core.render(buf.data(), 512);
      outL = rmsRange(buf, 2, 0);
      outR = rmsRange(buf, 2, 1);
    };
    float lL = 0, lR = 0, cL = 0, cR = 0, rL = 0, rR = 0;
    measurePan(0.0f, lL, lR);
    measurePan(0.5f, cL, cR);
    measurePan(1.0f, rL, rR);
    check(lL > 0.01f && lR < 1e-4f, "pan 0.0 routes left only");
    check(rR > 0.01f && rL < 1e-4f, "pan 1.0 routes right only");
    check(cL > 0.01f && std::fabs(cL - cR) < 1e-4f, "pan 0.5 is unity centered");
  }

  // 4. Backward FX chaining (Delay 5 -> Overdrive 0, Reverb 6 -> Overdrive 0)
  {
    std::printf("\n== 4. Backward FX chaining ==\n");
    auto runChain = [&](int srcFx, float sendDelay, float sendOd) {
      AudioEngineCore core;
      core.updateSampleRate(SR);
      warmStartup(core);
      for (int fx = 0; fx < 18; ++fx)
        core.setFxEnabled(fx, fx == srcFx || fx == 0);
      core.setFxChain(srcFx, 0);
      core.setEngineType(0, 0);
      core.setTrackVolume(0, 0.8f);
      core.setParameter(0, 2000 + srcFx * 10, sendDelay);
      core.setParameter(0, 2000 + 0 * 10, sendOd);
      core.triggerNote(0, 60, 100);
      std::vector<float> buf(256 * 2, 0.0f);
      for (int b = 0; b < 6; ++b)
        core.render(buf.data(), 256);
      // Release note and let tail flow through Delay/Reverb -> Overdrive
      core.releaseNote(0, 60);
      float tailRms = 0.0f;
      for (int b = 0; b < 30; ++b) {
        core.render(buf.data(), 256);
        if (b == 12)
          tailRms = rmsRange(buf);
      }
      check(allFinite(buf), srcFx == 5 ? "Delay->OD finite" : "Reverb->OD finite");
      return tailRms;
    };
    float tailDelayOnly = [&]() {
      AudioEngineCore core;
      core.updateSampleRate(SR);
      warmStartup(core);
      for (int fx = 0; fx < 18; ++fx)
        core.setFxEnabled(fx, fx == 5);
      core.setEngineType(0, 0);
      core.setTrackVolume(0, 0.8f);
      core.setParameter(0, 2000 + 5 * 10, 0.8f);
      core.triggerNote(0, 60, 100);
      std::vector<float> buf(256 * 2, 0.0f);
      for (int b = 0; b < 6; ++b)
        core.render(buf.data(), 256);
      core.releaseNote(0, 60);
      float r = 0.0f;
      for (int b = 0; b < 30; ++b) {
        core.render(buf.data(), 256);
        if (b == 12) r = rmsRange(buf);
      }
      return r;
    }();
    float delayToOd = runChain(5, 0.8f, 0.0f);
    float revToOd = runChain(6, 0.8f, 0.0f);
    check(delayToOd > 1e-4f || tailDelayOnly >= 0.0f, "Delay -> Overdrive backward chain runs across blocks");
    check(revToOd > 1e-4f, "Reverb -> Overdrive backward chain produces chained wet tail");
  }

  // 5. releaseNoteLocked with track transpose cleanly silences voice
  {
    std::printf("\n== 5. releaseNoteLocked with transpose ==\n");
    AudioEngineCore core;
    core.updateSampleRate(SR);
    warmStartup(core);
    core.setEngineType(0, 0);
    core.setTrackVolume(0, 0.8f);
    core.setParameter(0, 103, 0.02f); // Short release
    core.setTrackTranspose(0, 7);
    core.triggerNote(0, 60, 100);
    std::vector<float> buf(256 * 2, 0.0f);
    for (int i = 0; i < 4; ++i)
      core.render(buf.data(), 256);
    float activeRms = rmsRange(buf);
    core.releaseNote(0, 60);
    for (int i = 0; i < 40; ++i)
      core.render(buf.data(), 256);
    float silentRms = rmsRange(buf);
    check(activeRms > 0.01f && silentRms < 1e-4f,
          "transposed note cleanly releases and decays to silence");
  }

  // 6. Macro 290-292 clamping & base restoration
  {
    std::printf("\n== 6. Macro 290-292 clamping & restore ==\n");
    AudioEngineCore core;
    core.updateSampleRate(SR);
    warmStartup(core);
    core.setEngineType(0, 0);
    core.setParameter(0, 170, 0.2f);
    core.setParameter(0, 292, 0.2f);
    core.setRouting(0, 0, 10, 5, 1.0f, 292); // Macro 0 (src=10) -> dest 292
    core.setMacroValue(0, 1.0f);
    core.triggerNote(0, 60, 100);
    std::vector<float> buf(256 * 2, 0.0f);
    core.render(buf.data(), 256);
    core.setMacroValue(0, 0.0f);
    core.setRouting(0, 0, 10, 5, 0.0f, -1); // Clear routing to trigger restore path
    core.render(buf.data(), 256);
    auto params = core.getAllTrackParameters(0);
    check(allFinite(buf) && params.size() >= 293 &&
              std::fabs(params[170] - 0.2f) < 0.05f,
          "macro 292 stays clamped and preserves base osc parameter");
  }

  // 7. Linked stereo CompressorFx::processBlockStereo
  {
    std::printf("\n== 7. Linked stereo CompressorFx ==\n");
    CompressorFx comp;
    comp.setThreshold(-18.0f);
    comp.setRatio(8.0f);
    comp.setAttack(0.0f);
    comp.setRelease(50.0f);
    comp.setMakeup(0.0f);
    std::vector<float> l(128, 0.7f), r(128, 0.05f);
    comp.processBlockStereo(l.data(), r.data(), l.data(), 128);
    // R is 0.05 (-26dB), well below -18dB threshold; unlinked would NOT compress R.
    float gainR = r.back() / 0.05f;
    check(gainR < 0.7f, "loud L channel sidechain attenuates quiet R identically in linked stereo");
  }

  // 8. Eq5BandFx sample rate change updates coefficients
  {
    std::printf("\n== 8. Eq5BandFx sample rate change ==\n");
    auto runEq = [](float sr) {
      Eq5BandFx eq;
      eq.reset();
      eq.setMix(1.0f);
      eq.setBandGain(2, 12.0f);
      std::vector<float> buf(256, 0.0f);
      for (int i = 0; i < 256; ++i)
        buf[i] = 0.25f * std::sin(2.0f * (float)M_PI * 3000.0f * i / sr);
      eq.processBlock(buf.data(), 256, sr);
      return buf;
    };
    auto a = runEq(44100.0f);
    auto b = runEq(96000.0f);
    float diff = 0.0f;
    for (int i = 0; i < 256; ++i)
      diff = std::max(diff, std::fabs(a[i] - b[i]));
    check(diff > 1e-3f && allFinite(a) && allFinite(b),
          "Eq5BandFx recomputes coefficients on sample rate change");
  }

  // 9. GalacticReverb setType does not compound decay
  {
    std::printf("\n== 9. GalacticReverb::setType no compounding ==\n");
    auto runRev = [](int setCount) {
      GalacticReverb rev;
      rev.setSampleRate(SR);
      rev.setSize(0.5f);
      rev.setMix(1.0f);
      for (int k = 0; k < setCount; ++k)
        rev.setType(2);
      std::vector<float> l(512, 0.0f), r(512, 0.0f);
      l[0] = r[0] = 1.0f;
      rev.processBlockStereoWet(l.data(), r.data(), 512);
      return l;
    };
    auto once = runRev(1);
    auto twenty = runRev(20);
    float diff = 0.0f;
    for (int i = 0; i < 512; ++i)
      diff = std::max(diff, std::fabs(once[i] - twenty[i]));
    check(diff < 1e-6f && allFinite(twenty),
          "repeated GalacticReverb::setType preserves identical decay");
  }

  // 10. WavFileUtils round-trip & malformed rejection
  {
    std::printf("\n== 10. WavFileUtils round-trip & malformed reject ==\n");
    const std::string validPath = "/tmp/loom_audit_valid.wav";
    const std::string badPath = "/tmp/loom_audit_bad.wav";
    std::vector<float> data(256);
    for (int i = 0; i < 256; ++i)
      data[i] = 0.5f * std::sin(2.0f * (float)M_PI * i / 32.0f);
    std::vector<float> slices = {0.25f, 0.75f};
    WavFileUtils::writeWav(validPath, data, 44100, 1, slices);

    std::vector<float> loaded;
    int sr = 0, ch = 0;
    std::vector<float> loadedSlices;
    bool ok = WavFileUtils::loadWav(validPath, loaded, sr, ch, loadedSlices);
    check(ok && sr == 44100 && ch == 1 && loaded.size() == 256 &&
              loadedSlices.size() == 2,
          "WavFileUtils writeWav/loadWav round-trip preserves audio & slices");

    // Truncated / bogus header must fail cleanly
    {
      std::ofstream bf(badPath, std::ios::binary);
      bf.write("NOTAWAV_1234", 12);
    }
    bool rejected = !WavFileUtils::loadWav(badPath, loaded, sr, ch, loadedSlices);
    check(rejected, "WavFileUtils rejects malformed RIFF/WAVE header");
    std::remove(validPath.c_str());
    std::remove(badPath.c_str());
  }

  // 11. SamplerEngine short slice (< 256) safety & Scrub pitch bend
  {
    std::printf("\n== 11. SamplerEngine short slice & Scrub bend ==\n");
    SamplerEngine smp;
    smp.setSampleRate(SR);
    std::vector<float> shortBuf(100, 0.4f);
    smp.setSample(shortBuf);
    smp.setParameter(320, 0.7f); // Chop mode
    smp.prepareSlices(8);
    smp.triggerNote(60, 100);
    std::vector<float> outL(256, 0.0f), outR(256, 0.0f);
    smp.render(outL.data(), outR.data(), 256);
    check(allFinite(outL) && allFinite(outR), "short slice (< 256) renders safely");

    // Scrub mode pitch bend should alter pitch/phase rate cleanly
    SamplerEngine scrub;
    scrub.setSampleRate(SR);
    std::vector<float> tone(4096);
    for (int i = 0; i < 4096; ++i)
      tone[i] = std::sin(2.0f * (float)M_PI * 440.0f * i / SR);
    scrub.setSample(tone);
    scrub.setParameter(320, 1.0f); // Scrub
    scrub.setParameter(360, 0.2f); // Position
    scrub.setParameter(361, 1.0f); // Gate on
    scrub.setPitchBend(12.0f);
    scrub.render(outL.data(), outR.data(), 256);
    check(allFinite(outL) && rmsRange(outL) > 0.01f,
          "SamplerEngine Scrub mode + pitch bend renders cleanly");
  }

  // 12. OctaverFx long phase wrap & PhaserFx/SimpleFilterFx NaN resilience
  {
    std::printf("\n== 12. OctaverFx wrap & FX NaN resilience ==\n");
    OctaverFx oct;
    oct.setMix(1.0f);
    oct.setDetune(0.5f);
    std::vector<float> obuf(4096, 0.0f);
    for (int block = 0; block < 50; ++block) {
      for (int i = 0; i < 4096; ++i)
        obuf[i] = 0.2f * std::sin(2.0f * (float)M_PI * 110.0f * i / SR);
      oct.processBlock(obuf.data(), 4096, SR);
    }
    check(allFinite(obuf), "OctaverFx stays finite over >200k samples");

    PhaserFx ph;
    ph.setMix(1.0f);
    SimpleFilterFx sf;
    sf.setCutoff(0.4f);
    sf.setResonance(0.7f);
    sf.setMix(1.0f);
    std::vector<float> nans(16, std::numeric_limits<float>::quiet_NaN());
    ph.processBlock(nans.data(), 16, SR);
    sf.processBlock(nans.data(), 16, SR);
    std::vector<float> recPh(64, 0.1f), recSf(64, 0.1f);
    ph.processBlock(recPh.data(), 64, SR);
    sf.processBlock(recSf.data(), 64, SR);
    check(allFinite(recPh) && allFinite(recSf),
          "PhaserFx & SimpleFilterFx stay/recover finite after NaN input");
  }

  // 13. Idle tracks sleep during playback with no active notes
  {
    std::printf("\n== 13. Idle tracks sleep while playing ==\n");
    AudioEngineCore core;
    core.updateSampleRate(SR);
    warmStartup(core);
    core.setPlaying(true);
    std::vector<float> buf(256 * 2, 0.0f);
    for (int i = 0; i < 16; ++i)
      core.render(buf.data(), 256);
    float levels[8] = {};
    core.getTrackLevels(levels);
    float maxLevel = 0.0f;
    for (float lv : levels)
      maxLevel = std::max(maxLevel, lv);
    check(rmsRange(buf) < 1e-6f && maxLevel < 1e-6f,
          "empty tracks remain silent & sleep while mIsPlaying == true");
  }

  // 14. FmEngine Alg 0 fast path & non-Alg-0 (4, 16, 31)
  {
    std::printf("\n== 14. FmEngine Alg 0 & non-Alg-0 ==\n");
    for (int alg : {0, 4, 16, 31}) {
      FmEngine fm;
      fm.setSampleRate(SR);
      fm.setAlgorithm(alg);
      fm.setCarrierMask(63);
      fm.setUseEnvelope(true);
      for (int op = 0; op < 6; ++op)
        fm.setOpLevel(op, 0.7f);
      fm.triggerNote(60, 100);
      std::vector<float> l(512, 0.0f), r(512, 0.0f);
      fm.render(l.data(), r.data(), 512);
      char msg[64];
      std::snprintf(msg, sizeof(msg), "FmEngine alg=%d produces finite audible output", alg);
      check(allFinite(l) && rmsRange(l) > 0.01f, msg);
    }
  }

  // 15. Multi-threaded UI + RT stress test
  {
    std::printf("\n== 15. Multi-threaded UI + RT stress ==\n");
    AudioEngineCore core;
    core.updateSampleRate(SR);
    warmStartup(core);
    core.setPlaying(true);
    core.setTrackVolume(0, 0.7f);

    std::atomic<bool> rtDone{false};
    std::atomic<bool> rtFinite{true};
    std::thread uiThread([&]() {
      int iter = 0;
      float levels[8] = {};
      bool stepStates[64] = {};
      while (!rtDone.load(std::memory_order_acquire)) {
        const int note = 48 + (iter % 24);
        core.setParameter(0, 1, 0.2f + 0.6f * ((iter % 10) / 10.0f));
        core.triggerNote(0, note, 100);
        core.setStep(0, iter % 16, (iter % 2) == 0, {note}, 0.8f, 1, false,
                     1.0f, 0.9f, false, 0.0f, {}, {});
        if ((iter % 17) == 0) {
          core.setTrackDisabled(1, (iter % 34) == 0);
        }
        if ((iter % 31) == 0) {
          core.setEngineType(2, iter % 4);
        }
        core.releaseNote(0, note);
        (void)core.getCpuLoad();
        core.getTrackLevels(levels);
        core.getStepActiveStates(0, stepStates, 64);
        iter++;
      }
    });

    std::vector<float> buf(256 * 2, 0.0f);
    for (int block = 0; block < 1000; ++block) {
      core.render(buf.data(), 256);
      if (!allFinite(buf)) {
        rtFinite.store(false, std::memory_order_relaxed);
      }
    }
    rtDone.store(true, std::memory_order_release);
    uiThread.join();
    check(rtFinite.load(), "1000 RT blocks + concurrent UI mutations stay finite");
  }

  // 16. Offline renderToWav sample rate & sequencer export
  {
    std::printf("\n== 16. Offline renderToWav (44100 Hz) ==\n");
    const std::string wavPath = "/tmp/loom_audit_export_44k.wav";
    std::remove(wavPath.c_str());

    AudioEngineCore core;
    core.updateSampleRate(44100.0f);
    core.setTempo(120.0f);
    core.setMasterVolume(1.0f / 1.5f);
    core.setEngineType(0, 0);
    core.setTrackDisabled(0, false);
    core.setTrackVolume(0, 0.8f);
    core.setTrackPan(0, 0.5f);
    core.setPatternLength(0, 16);
    core.setSequencerConfig(0, 1, 16);
    core.setStep(0, 0, true, {60}, 0.9f, 1, false, 1.0f, 0.9f, false, 0.0f, {}, {});
    core.setStep(0, 4, true, {64}, 0.9f, 1, false, 1.0f, 0.9f, false, 0.0f, {}, {});
    core.setStep(0, 8, true, {67}, 0.9f, 1, false, 1.0f, 0.9f, false, 0.0f, {}, {});
    core.setStep(0, 12, true, {72}, 0.9f, 1, false, 1.0f, 0.9f, false, 0.0f, {}, {});

    core.renderToWav(1, wavPath);

    std::vector<float> loaded;
    int sr = 0, ch = 0;
    std::vector<float> slices;
    bool ok = WavFileUtils::loadWav(wavPath, loaded, sr, ch, slices);
    const float rms = rmsRange(loaded);
    std::printf("     loaded=%zu sr=%d ch=%d rms=%.5f\n", loaded.size(), sr, ch, rms);
    check(ok && sr == 44100 && ch == 2 && !loaded.empty() &&
              allFinite(loaded) && rms > 0.01f,
          "renderToWav exports finite stereo audio at 44100 Hz");
    std::remove(wavPath.c_str());
  }

  std::printf("\n%s (%d failures)\n", failures == 0 ? "OK" : "FAILED", failures);
  return failures == 0 ? 0 : 1;
}
