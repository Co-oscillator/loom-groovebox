#ifdef OS_MACOS
#include "MacAudioEngine.h"
using PlatformAudioEngine = MacAudioEngine;
#else
#include "AudioEngine.h"
using PlatformAudioEngine = AudioEngine;
#endif

#include <jni.h>
#include <algorithm>
#include <memory>
#include <shared_mutex>
#include <string>
#include <vector>

namespace {

std::shared_mutex gEngineMutex;
std::unique_ptr<PlatformAudioEngine> engine;

class JniStringView {
public:
  JniStringView(JNIEnv *env, jstring str) : mEnv(env), mStr(str) {
    if (mEnv && mStr) {
      mChars = mEnv->GetStringUTFChars(mStr, nullptr);
    }
  }
  ~JniStringView() {
    if (mEnv && mStr && mChars) {
      mEnv->ReleaseStringUTFChars(mStr, mChars);
    }
  }
  JniStringView(const JniStringView &) = delete;
  JniStringView &operator=(const JniStringView &) = delete;

  bool valid() const { return mChars != nullptr; }
  std::string toString() const {
    return mChars ? std::string(mChars) : std::string();
  }

private:
  JNIEnv *mEnv;
  jstring mStr;
  const char *mChars = nullptr;
};

template <typename JArray, typename JElem,
          JElem *(JNIEnv::*GetFn)(JArray, jboolean *),
          void (JNIEnv::*ReleaseFn)(JArray, JElem *, jint)>
class JniArrayView {
public:
  JniArrayView(JNIEnv *env, JArray arr) : mEnv(env), mArr(arr) {
    if (mEnv && mArr) {
      mLen = mEnv->GetArrayLength(mArr);
      if (mLen > 0) {
        mData = (mEnv->*GetFn)(mArr, nullptr);
      }
    }
  }
  ~JniArrayView() {
    if (mEnv && mArr && mData) {
      (mEnv->*ReleaseFn)(mArr, mData, JNI_ABORT);
    }
  }
  JniArrayView(const JniArrayView &) = delete;
  JniArrayView &operator=(const JniArrayView &) = delete;

  jsize size() const { return mLen; }
  const JElem *data() const { return mData; }
  bool valid() const { return mData != nullptr && mLen > 0; }

private:
  JNIEnv *mEnv;
  JArray mArr;
  jsize mLen = 0;
  JElem *mData = nullptr;
};

using JniIntArrayView = JniArrayView<jintArray, jint,
                                     &JNIEnv::GetIntArrayElements,
                                     &JNIEnv::ReleaseIntArrayElements>;
using JniFloatArrayView = JniArrayView<jfloatArray, jfloat,
                                       &JNIEnv::GetFloatArrayElements,
                                       &JNIEnv::ReleaseFloatArrayElements>;
using JniBoolArrayView = JniArrayView<jbooleanArray, jboolean,
                                      &JNIEnv::GetBooleanArrayElements,
                                      &JNIEnv::ReleaseBooleanArrayElements>;

} // namespace

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nInit(JNIEnv *env, jobject thiz) {
  std::unique_lock<std::shared_mutex> lock(gEngineMutex);
  engine.reset();
  engine = std::make_unique<PlatformAudioEngine>();
}

extern "C" JNIEXPORT jint JNICALL
Java_com_groovebox_NativeLib_nGetAudioThreadTid(JNIEnv *env, jobject thiz) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  return engine ? engine->getAudioThreadTid() : -1;
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nStart(JNIEnv *env, jobject thiz) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->start();
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nStop(JNIEnv *env, jobject thiz) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->stop();
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nSetTempo(JNIEnv *env, jobject thiz, jfloat bpm) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setTempo(bpm);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetPlaying(
    JNIEnv *env, jobject thiz, jboolean playing) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setPlaying(playing);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetStep(
    JNIEnv *env, jobject thiz, jint track_index, jint step_index,
    jboolean active, jintArray notes, jfloat velocity, jint ratchet,
    jboolean punch, jfloat probability, jfloat gate, jboolean is_skipped,
    jfloat sub_step_offset, jfloatArray note_offsets,
    jfloatArray note_velocities) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (!engine)
    return;

  std::vector<int> noteVec;
  std::vector<float> offsetVec;
  std::vector<float> velVec;
  bool hasNotes = false;

  JniIntArrayView notesView(env, notes);
  if (notesView.valid()) {
    hasNotes = true;
    int cap = (notesView.size() > 16) ? 16 : static_cast<int>(notesView.size());
    noteVec.reserve(cap);
    for (int i = 0; i < cap; ++i)
      noteVec.push_back(notesView.data()[i]);

    JniFloatArrayView offsetView(env, note_offsets);
    if (offsetView.valid() && offsetView.size() >= cap) {
      offsetVec.reserve(cap);
      for (int i = 0; i < cap; ++i)
        offsetVec.push_back(offsetView.data()[i]);
    }

    JniFloatArrayView velView(env, note_velocities);
    if (velView.valid() && velView.size() >= cap) {
      velVec.reserve(cap);
      for (int i = 0; i < cap; ++i)
        velVec.push_back(velView.data()[i]);
    }
  }

  // Safety: If no notes are provided, the step CANNOT be active.
  bool safeActive = (active && hasNotes);

  // Deep Sanitization: Clamp all inputs to valid ranges
  float safeVelocity = std::max(0.0f, std::min(1.0f, velocity));
  float safeGate = std::max(0.0f, std::min(8.0f, gate));
  float safeProb = std::max(0.0f, std::min(1.0f, probability));
  int safeRatchet = std::max(1, std::min(16, ratchet));
  float safeSubStep = std::max(0.0f, std::min(1.0f, sub_step_offset));

  // Clamp notes to MIDI range 0-127
  for (int &n : noteVec) {
    if (n < 0)
      n = 0;
    else if (n > 127)
      n = 127;
  }

  engine->getCore().setStep(track_index, step_index, safeActive, noteVec,
                            safeVelocity, safeRatchet, punch, safeProb, safeGate,
                            is_skipped, safeSubStep, offsetVec, velVec);
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nSetSequencerConfig(JNIEnv *env, jobject thiz,
                                                jint track_index,
                                                jint num_pages,
                                                jint steps_per_page) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setSequencerConfig(track_index, num_pages, steps_per_page);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetTrackVolume(
    JNIEnv *env, jobject thiz, jint track_index, jfloat volume) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setTrackVolume(track_index, volume);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetEngineType(
    JNIEnv *env, jobject thiz, jint track_index, jint type) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine) {
    engine->getCore().setEngineType(track_index, type);
    engine->refreshInputStreamState();
  }
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nTriggerNote(
    JNIEnv *env, jobject thiz, jint track_index, jint note, jint velocity) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().triggerNote(track_index, note, velocity);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nReleaseNote(
    JNIEnv *env, jobject thiz, jint track_index, jint note) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().releaseNote(track_index, note);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetArpRate(
    JNIEnv *env, jobject thiz, jint track_index, jfloat rate,
    jint division_mode) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setArpRate(track_index, rate, division_mode);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetArpStrum(
    JNIEnv *env, jobject thiz, jint track_index, jfloat strum) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setArpStrum(track_index, strum);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetParameter(
    JNIEnv *env, jobject thiz, jint track_index, jint parameter_id,
    jfloat value) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setParameter(track_index, parameter_id, value);
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nSetParameterPreview(JNIEnv *env, jobject thiz,
                                                 jint track_index,
                                                 jint parameter_id,
                                                 jfloat value) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setParameterPreview(track_index, parameter_id, value);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetRouting(
    JNIEnv *env, jobject thiz, jint dest_track, jint source_track, jint source,
    jint dest, jfloat amount, jint dest_param_id) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setRouting(dest_track, source_track, source, dest, amount,
                                 dest_param_id);
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nSetSwing(JNIEnv *env, jobject thiz, jfloat swing) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setSwing(swing);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetTrackHumanize(
    JNIEnv *env, jobject thiz, jint track_index, jfloat amount) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setTrackHumanize(track_index, amount);
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nSetPlaybackDirection(JNIEnv *env, jobject thiz,
                                                  jint track_index,
                                                  jint direction) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setPlaybackDirection(track_index, direction);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nExportAudio(
    JNIEnv *env, jobject thiz, jint num_repeats, jstring path) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (!engine)
    return;
  JniStringView pathView(env, path);
  if (pathView.valid()) {
    engine->getCore().renderToWav(num_repeats, pathView.toString());
  }
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetIsRandomOrder(
    JNIEnv *env, jobject thiz, jint track_index, jboolean is_random) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setIsRandomOrder(track_index, is_random);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetIsJumpMode(
    JNIEnv *env, jobject thiz, jint track_index, jboolean is_jump) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setIsJumpMode(track_index, is_jump);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetParameterLock(
    JNIEnv *env, jobject thiz, jint track_index, jint step_index,
    jint parameter_id, jfloat value) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setParameterLock(track_index, step_index, parameter_id, value);
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nClearParameterLocks(JNIEnv *env, jobject thiz,
                                                 jint track_index,
                                                 jint step_index) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().clearParameterLocks(track_index, step_index);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetIsRecording(
    JNIEnv *env, jobject thiz, jboolean is_recording) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setIsRecording(is_recording);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetResampling(
    JNIEnv *env, jobject thiz, jboolean is_resampling) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setResampling(is_resampling);
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nSetRecordingSource(JNIEnv *env, jobject thiz,
                                                jint source) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine) {
    engine->getCore().setRecordingSource(source);
    engine->refreshInputStreamState();
  }
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nSetInputDevice(JNIEnv *env, jobject thiz,
                                             jint device_id) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setInputDevice(device_id);
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nSetAudioOutputDevice(JNIEnv *env, jobject thiz,
                                                   jint device_id) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->setOutputDevice(device_id);
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nPushSystemAudioSamples(JNIEnv *env, jobject thiz,
                                                    jfloatArray data) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (!engine)
    return;
  JniFloatArrayView view(env, data);
  if (view.valid()) {
    engine->getCore().pushSystemAudioSamples(view.data(), static_cast<int>(view.size()));
  }
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetPatternLength(
    JNIEnv *env, jobject thiz, jint track_index, jint length) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setPatternLength(track_index, length);
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nSetSelectedFmDrumInstrument(JNIEnv *env,
                                                         jobject thiz,
                                                         jint track_index,
                                                         jint drum_index) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setSelectedFmDrumInstrument(track_index, drum_index);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nJumpToStep(
    JNIEnv *env, jobject thiz, jint step_index) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().jumpToStep(step_index);
}

extern "C" JNIEXPORT jint JNICALL Java_com_groovebox_NativeLib_nGetCurrentStep(
    JNIEnv *env, jobject thiz, jint track_index, jint drum_index) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    return engine->getCore().getCurrentStep(track_index, drum_index);
  return 0;
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetArpConfig(
    JNIEnv *env, jobject thiz, jint track_index, jint mode, jint octaves,
    jint inversion, jboolean is_latched, jboolean is_mutated,
    jobjectArray rhythms, jintArray sequence, jfloatArray gate_lengths,
    jfloat probability, jfloat weird) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (!engine)
    return;

  std::vector<std::vector<bool>> rhythmVecs;
  if (rhythms != nullptr) {
    jsize rows = env->GetArrayLength(rhythms);
    rhythmVecs.reserve(rows);
    for (int i = 0; i < rows; ++i) {
      jbooleanArray rowArr =
          static_cast<jbooleanArray>(env->GetObjectArrayElement(rhythms, i));
      std::vector<bool> rowVec;
      if (rowArr) {
        {
          JniBoolArrayView rowView(env, rowArr);
          if (rowView.valid()) {
            rowVec.reserve(rowView.size());
            for (int j = 0; j < rowView.size(); ++j)
              rowVec.push_back(rowView.data()[j] != JNI_FALSE);
          }
        }
        env->DeleteLocalRef(rowArr);
      }
      rhythmVecs.push_back(std::move(rowVec));
    }
  }

  std::vector<int> seqVec;
  JniIntArrayView seqView(env, sequence);
  if (seqView.valid()) {
    seqVec.assign(seqView.data(), seqView.data() + seqView.size());
  }

  std::vector<float> gateVec;
  JniFloatArrayView gateView(env, gate_lengths);
  if (gateView.valid()) {
    gateVec.assign(gateView.data(), gateView.data() + gateView.size());
  }

  engine->getCore().setArpConfig(track_index, mode, octaves, inversion, is_latched,
                                 is_mutated, rhythmVecs, seqVec, gateVec,
                                 probability, weird);
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nCopyArpeggiator(JNIEnv *env, jobject thiz,
                                              jint src_track, jint dest_track,
                                              jboolean live) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().copyArpeggiator(src_track, dest_track, live);
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nPanic(JNIEnv *env, jobject thiz) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().panic();
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_groovebox_NativeLib_nGetGranularPlayheads(JNIEnv *env, jobject thiz,
                                                  jint track_index) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  const int MAX_GRAINS = 64;
  jfloatArray result = env->NewFloatArray(MAX_GRAINS * 2);
  if (!result)
    return nullptr;
  if (engine) {
    GranularEngine::PlayheadInfo info[MAX_GRAINS];
    for (int i = 0; i < MAX_GRAINS; ++i) {
      info[i].pos = -1.0f;
      info[i].vol = 0.0f;
    }

    engine->getCore().getGranularPlayheads(track_index, info, MAX_GRAINS);

    jfloat buffer[MAX_GRAINS * 2];
    for (int i = 0; i < MAX_GRAINS; ++i) {
      buffer[i * 2] = info[i].pos;
      buffer[i * 2 + 1] = info[i].vol;
    }
    env->SetFloatArrayRegion(result, 0, MAX_GRAINS * 2, buffer);
  }
  return result;
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSaveSample(
    JNIEnv *env, jobject thiz, jint track_index, jstring path) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (!engine)
    return;
  JniStringView pathView(env, path);
  if (pathView.valid()) {
    engine->getCore().saveSample(track_index, pathView.toString());
  }
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nLoadSample(
    JNIEnv *env, jobject thiz, jint track_index, jstring path) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (!engine)
    return;
  JniStringView pathView(env, path);
  if (pathView.valid()) {
    engine->getCore().loadSample(track_index, pathView.toString());
  }
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nStartRecordingSample(JNIEnv *env, jobject thiz,
                                                  jint track_index) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine) {
    engine->getCore().startRecordingSample(track_index);
    engine->refreshInputStreamState();
  }
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nStopRecordingSample(JNIEnv *env, jobject thiz,
                                                 jint track_index) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine) {
    engine->getCore().stopRecordingSample(track_index);
    engine->refreshInputStreamState();
  }
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nSetRecordingLocked(JNIEnv *env, jobject thiz,
                                                jboolean locked) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setRecordingLocked(locked);
}

extern "C" JNIEXPORT jlong JNICALL Java_com_groovebox_NativeLib_nGetSampleLength(
    JNIEnv *env, jobject thiz, jint track_index) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine) {
    return static_cast<jlong>(engine->getCore().getSampleLength(track_index));
  }
  return 0;
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_groovebox_NativeLib_nGetWaveform(JNIEnv *env, jobject thiz,
                                         jint track_index) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine) {
    std::vector<float> waveform = engine->getCore().getSamplerWaveform(track_index, 500);
    jfloatArray result = env->NewFloatArray(static_cast<jsize>(waveform.size()));
    if (result && !waveform.empty()) {
      env->SetFloatArrayRegion(result, 0, static_cast<jsize>(waveform.size()),
                               waveform.data());
    }
    return result;
  }
  return env->NewFloatArray(0);
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_groovebox_NativeLib_nGetFxSends(JNIEnv *env, jobject thiz,
                                        jint track_index) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine) {
    float buffer[18] = {};
    engine->getCore().getFxSends(track_index, buffer);
    jfloatArray result = env->NewFloatArray(18);
    if (result)
      env->SetFloatArrayRegion(result, 0, 18, buffer);
    return result;
  }
  return env->NewFloatArray(0);
}

extern "C" JNIEXPORT jfloatArray JNICALL Java_com_groovebox_NativeLib_nGetFxMix(
    JNIEnv *env, jobject thiz, jint track_index) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine) {
    float buffer[18] = {};
    engine->getCore().getFxMix(track_index, buffer);
    jfloatArray result = env->NewFloatArray(18);
    if (result)
      env->SetFloatArrayRegion(result, 0, 18, buffer);
    return result;
  }
  return env->NewFloatArray(0);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetSlices(
    JNIEnv *env, jobject thiz, jint track_index, jintArray starts,
    jintArray ends) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (!engine)
    return;
  JniIntArrayView startView(env, starts);
  JniIntArrayView endView(env, ends);
  jsize len = std::min(startView.size(), endView.size());
  if (startView.valid() && endView.valid() && len > 0) {
    std::vector<int> vStarts(startView.data(), startView.data() + len);
    std::vector<int> vEnds(endView.data(), endView.data() + len);
    engine->getCore().setSlices(track_index, vStarts, vEnds);
  }
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nTrimSample(
    JNIEnv *env, jobject thiz, jint track_index) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().trimSample(track_index);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nResetSampler(
    JNIEnv *env, jobject thiz, jint track_index) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().resetSampler(track_index);
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_groovebox_NativeLib_nGetSlicePoints(JNIEnv *env, jobject thiz,
                                            jint track_index) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine) {
    std::vector<float> points = engine->getCore().getSamplerSlicePoints(track_index);
    jfloatArray result = env->NewFloatArray(static_cast<jsize>(points.size()));
    if (result && !points.empty()) {
      env->SetFloatArrayRegion(result, 0, static_cast<jsize>(points.size()),
                               points.data());
    }
    return result;
  }
  return env->NewFloatArray(0);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nClearSequencer(
    JNIEnv *env, jobject thiz, jint track_index) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().clearSequencer(track_index);
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_groovebox_NativeLib_nGetStepNotes(JNIEnv *env, jobject thiz,
                                          jint track_index, jint step_index,
                                          jint drum_index) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine) {
    std::lock_guard<std::recursive_mutex> coreLock(engine->getCore().getLock());
    const std::vector<AudioEngineCore::Track> &tracks =
        engine->getCore().getTracks();
    std::vector<int> notes;
    if (track_index >= 0 && track_index < static_cast<int>(tracks.size())) {
      const AudioEngineCore::Track &t = tracks[track_index];
      const Sequencer &seq = (drum_index >= 0 && drum_index < 16)
                                 ? t.drumSequencers[drum_index]
                                 : t.sequencer;
      const std::vector<Step> &steps = seq.getSteps();
      if (step_index >= 0 && step_index < static_cast<int>(steps.size())) {
        for (const auto &ni : steps[step_index].notes) {
          notes.push_back(ni.note);
        }
      }
    }
    jintArray result = env->NewIntArray(static_cast<jsize>(notes.size()));
    if (result && !notes.empty()) {
      env->SetIntArrayRegion(result, 0, static_cast<jsize>(notes.size()),
                             reinterpret_cast<const jint *>(notes.data()));
    }
    return result;
  }
  return env->NewIntArray(0);
}

extern "C" JNIEXPORT jfloat JNICALL
Java_com_groovebox_NativeLib_nGetStepVelocity(JNIEnv *env, jobject thiz,
                                             jint track_index, jint step_index,
                                             jint drum_index) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine) {
    std::lock_guard<std::recursive_mutex> coreLock(engine->getCore().getLock());
    const std::vector<AudioEngineCore::Track> &tracks =
        engine->getCore().getTracks();
    if (track_index >= 0 && track_index < static_cast<int>(tracks.size())) {
      const AudioEngineCore::Track &t = tracks[track_index];
      const Sequencer &seq = (drum_index >= 0 && drum_index < 16)
                                 ? t.drumSequencers[drum_index]
                                 : t.sequencer;
      const std::vector<Step> &steps = seq.getSteps();
      if (step_index >= 0 && step_index < static_cast<int>(steps.size())) {
        if (!steps[step_index].notes.empty()) {
          return steps[step_index].notes[0].velocity;
        }
      }
    }
  }
  return 0.8f;
}

extern "C" JNIEXPORT jfloat JNICALL Java_com_groovebox_NativeLib_nGetStepSubStep(
    JNIEnv *env, jobject thiz, jint track_index, jint step_index,
    jint drum_index) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine) {
    std::lock_guard<std::recursive_mutex> coreLock(engine->getCore().getLock());
    const std::vector<AudioEngineCore::Track> &tracks =
        engine->getCore().getTracks();
    if (track_index >= 0 && track_index < static_cast<int>(tracks.size())) {
      const AudioEngineCore::Track &t = tracks[track_index];
      const Sequencer &seq = (drum_index >= 0 && drum_index < 16)
                                 ? t.drumSequencers[drum_index]
                                 : t.sequencer;
      const std::vector<Step> &steps = seq.getSteps();
      if (step_index >= 0 && step_index < static_cast<int>(steps.size())) {
        if (!steps[step_index].notes.empty()) {
          return steps[step_index].notes[0].subStepOffset;
        }
      }
    }
  }
  return 0.0f;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_groovebox_NativeLib_nGetStepActive(JNIEnv *env, jobject thiz,
                                           jint track_index, jint step_index,
                                           jint drum_index) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine) {
    return engine->getCore().getStepActive(track_index, step_index, drum_index);
  }
  return false;
}

extern "C" JNIEXPORT jfloat JNICALL
Java_com_groovebox_NativeLib_nGetCpuLoad(JNIEnv *env, jobject thiz) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine) {
    return engine->getCore().getCpuLoad();
  }
  return 0.0f;
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_groovebox_NativeLib_nGetTrackLevels(JNIEnv *env, jobject thiz) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  jfloatArray result = env->NewFloatArray(8);
  if (!result)
    return nullptr;
  float levels[8] = {0.0f};
  if (engine) {
    engine->getCore().getTrackLevels(levels);
  }
  env->SetFloatArrayRegion(result, 0, 8, levels);
  return result;
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nSetGenericLfoParam(JNIEnv *env, jobject thiz,
                                                jint lfo_index, jint param_id,
                                                jfloat value) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setGenericLfoParam(lfo_index, param_id, value);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetMacroValue(
    JNIEnv *env, jobject thiz, jint macro_index, jfloat value) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setMacroValue(macro_index, value);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetMacroSource(
    JNIEnv *env, jobject thiz, jint macro_index, jint source_type,
    jint source_index, jint source_track_index) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setMacroSource(macro_index, source_type, source_index,
                                     source_track_index);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetFxChain(
    JNIEnv *env, jobject thiz, jint source_fx, jint dest_fx) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setFxChain(source_fx, dest_fx);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetFxEnabled(
    JNIEnv *env, jobject thiz, jint fx_index, jboolean enabled) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setFxEnabled(fx_index, enabled);
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nSetPerformanceProfile(JNIEnv *env, jobject thiz,
                                                    jint profile) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setPerformanceProfile(profile);
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_groovebox_NativeLib_nFetchMidiEvents(JNIEnv *env, jobject thiz) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (!engine)
    return env->NewIntArray(0);

  const int MAX_EVENTS = 64;
  int buffer[MAX_EVENTS * 5]; // type, ch, d1, d2, trackIndex

  int count = engine->getCore().fetchMidiEvents(buffer, MAX_EVENTS);
  if (count <= 0)
    return env->NewIntArray(0);

  jintArray result = env->NewIntArray(count * 5);
  if (result)
    env->SetIntArrayRegion(result, 0, count * 5, buffer);
  return result;
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetMasterVolume(
    JNIEnv *env, jobject thiz, jfloat volume) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setMasterVolume(volume);
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nSetTrackTranspose(JNIEnv *env, jobject thiz,
                                               jint trackIndex,
                                               jint semitones) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setTrackTranspose(trackIndex, semitones);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetPadMod(
    JNIEnv *env, jobject thiz, jint track_index, jfloat value) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setPadMod(track_index, value);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetPitchBend(
    JNIEnv *env, jobject thiz, jint trackIndex, jfloat semitones) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setPitchBend(trackIndex, semitones);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nBeginVoicePadMod(
    JNIEnv *env, jobject thiz, jint trackIndex, jint note) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().beginVoicePadMod(trackIndex, note);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetVoicePadMod(
    JNIEnv *env, jobject thiz, jint trackIndex, jint note, jfloat normX,
    jfloat normY) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setVoicePadMod(trackIndex, note, normX, normY);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nEndVoicePadMod(
    JNIEnv *env, jobject thiz, jint trackIndex, jint note) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().endVoicePadMod(trackIndex, note);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetPadModRouting(
    JNIEnv *env, jobject thiz, jint trackIndex, jint xDest, jfloat xInt,
    jint yDest, jfloat yInt, jboolean polyMode) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine) {
    engine->getCore().setPadModRouting(trackIndex, xDest, xInt, yDest, yInt,
                                       polyMode == JNI_TRUE);
  }
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nLoadFmPreset(
    JNIEnv *env, jobject thiz, jint track_index, jint preset_id) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().loadFmPreset(track_index, preset_id);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetAppDataDir(
    JNIEnv *env, jobject thiz, jstring path) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (!engine)
    return;
  JniStringView pathView(env, path);
  if (pathView.valid()) {
    engine->getCore().setAppDataDir(pathView.toString());
  }
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nLoadWavetable(
    JNIEnv *env, jobject thiz, jint track_index, jstring path) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (!engine)
    return;
  JniStringView pathView(env, path);
  if (pathView.valid()) {
    engine->getCore().loadWavetable(track_index, pathView.toString());
  }
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nLoadSoundFont(
    JNIEnv *env, jobject thiz, jint track_index, jstring path) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (!engine)
    return;
  JniStringView pathView(env, path);
  if (pathView.valid()) {
    engine->getCore().loadSoundFont(track_index, pathView.toString());
  }
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nSetSoundFontPreset(JNIEnv *env, jobject thiz,
                                                jint track_index,
                                                jint preset_index) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setSoundFontPreset(track_index, preset_index);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_groovebox_NativeLib_nGetSoundFontPresetCount(JNIEnv *env, jobject thiz,
                                                     jint track_index) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    return engine->getCore().getSoundFontPresetCount(track_index);
  return 0;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_groovebox_NativeLib_nGetSoundFontPresetName(JNIEnv *env, jobject thiz,
                                                    jint track_index,
                                                    jint preset_index) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine) {
    std::string name =
        engine->getCore().getSoundFontPresetName(track_index, preset_index);
    return env->NewStringUTF(name.c_str());
  }
  return env->NewStringUTF("");
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nLoadDefaultWavetable(JNIEnv *env, jobject thiz,
                                                  jint track_index) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().loadDefaultWavetable(track_index);
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nLoadAppState(JNIEnv *env, jobject thiz) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().loadAppState();
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_groovebox_NativeLib_nGetLastSamplePath(JNIEnv *env, jobject thiz,
                                               jint track_index) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine) {
    std::string path = engine->getCore().getLastSamplePath(track_index);
    return env->NewStringUTF(path.c_str());
  }
  return env->NewStringUTF("");
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nSetClockMultiplier(JNIEnv *env, jobject thiz,
                                                jint track_index,
                                                jfloat multiplier) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setClockMultiplier(track_index, multiplier);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetArpTriplet(
    JNIEnv *env, jobject thiz, jint track_index, jboolean is_triplet) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setArpTriplet(track_index, is_triplet);
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_groovebox_NativeLib_nGetAllTrackParameters(JNIEnv *env, jobject thiz,
                                                   jint track_index) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine) {
    std::vector<float> params =
        engine->getCore().getAllTrackParameters(track_index);
    jfloatArray result = env->NewFloatArray(static_cast<jsize>(params.size()));
    if (result && !params.empty()) {
      env->SetFloatArrayRegion(result, 0, static_cast<jsize>(params.size()),
                               params.data());
    }
    return result;
  }
  return env->NewFloatArray(0);
}

extern "C" JNIEXPORT jbooleanArray JNICALL
Java_com_groovebox_NativeLib_nGetAllStepActiveStates(JNIEnv *env, jobject thiz,
                                                     jint track_index) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine && track_index >= 0 && track_index < 8) {
    const int MAX_STEPS = 64;
    bool states[MAX_STEPS] = {false};
    engine->getCore().getStepActiveStates(track_index, states, MAX_STEPS);

    jbooleanArray result = env->NewBooleanArray(MAX_STEPS);
    if (!result)
      return nullptr;
    jboolean temp[MAX_STEPS];
    for (int i = 0; i < MAX_STEPS; ++i) {
      temp[i] = states[i] ? JNI_TRUE : JNI_FALSE;
    }
    env->SetBooleanArrayRegion(result, 0, MAX_STEPS, temp);
    return result;
  }
  return env->NewBooleanArray(0);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetFilterMode(
    JNIEnv *env, jobject thiz, jint track_index, jint mode) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setFilterMode(track_index, mode);
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nRestorePresets(JNIEnv *env, jobject thiz) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().restorePresets();
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nRestoreTrackPreset(JNIEnv *env, jobject thiz,
                                                jint track_index) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().restoreTrackPreset(track_index);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSaveTrackPreset(
    JNIEnv *env, jobject thiz, jint track_index) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().saveTrackPreset(track_index);
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nSaveTrackPresetToPath(JNIEnv *env, jobject thiz,
                                                   jint track_index,
                                                   jstring path) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (!engine)
    return;
  JniStringView pathView(env, path);
  if (pathView.valid()) {
    engine->getCore().saveTrackPresetToPath(track_index, pathView.toString());
  }
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_groovebox_NativeLib_nFetchEngineEvents(JNIEnv *env, jobject thiz) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine) {
    int buffer[300]; // Max 100 events
    int count = engine->getCore().fetchEngineEvents(buffer, 100);
    if (count <= 0)
      return env->NewIntArray(0);
    jintArray result = env->NewIntArray(count * 3);
    if (result)
      env->SetIntArrayRegion(result, 0, count * 3, buffer);
    return result;
  }
  return env->NewIntArray(0);
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_groovebox_NativeLib_nGetRecordedSampleData(JNIEnv *env, jobject thiz,
                                                   jint track_index,
                                                   jfloat target_sample_rate) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine) {
    std::vector<float> data =
        engine->getCore().getRecordedSampleData(track_index, target_sample_rate);
    if (!data.empty()) {
      jfloatArray result = env->NewFloatArray(static_cast<jsize>(data.size()));
      if (result) {
        env->SetFloatArrayRegion(result, 0, static_cast<jsize>(data.size()),
                                 data.data());
      }
      return result;
    }
  }
  return nullptr;
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nSetSoundFontMapping(JNIEnv *env, jobject thiz,
                                                 jint track_index,
                                                 jint knob_index,
                                                 jint param_id) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setSoundFontMapping(track_index, knob_index, param_id);
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_groovebox_NativeLib_nGetActiveNoteMask(JNIEnv *env, jobject thiz,
                                               jint track_index) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    return static_cast<jlong>(engine->getCore().getActiveNoteMask(track_index));
  return 0;
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nSetChordProgConfig(JNIEnv *env, jobject thiz,
                                                jint track_index,
                                                jboolean enabled, jint mood,
                                                jint complexity) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine) {
    engine->getCore().setChordProgConfig(track_index, enabled, mood, complexity);
  }
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetScaleConfig(
    JNIEnv *env, jobject thiz, jint root_note, jintArray intervals) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (!engine)
    return;
  std::vector<int> intervalVec;
  JniIntArrayView view(env, intervals);
  if (view.valid()) {
    intervalVec.assign(view.data(), view.data() + view.size());
  }
  engine->getCore().setScaleConfig(root_note, intervalVec);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetTrackActive(
    JNIEnv *env, jobject thiz, jint track_index, jboolean active) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setTrackActive(track_index, active);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetTrackDisabled(
    JNIEnv *env, jobject thiz, jint track_index, jboolean disabled) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setTrackDisabled(track_index, disabled);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetTrackPan(
    JNIEnv *env, jobject thiz, jint track_index, jfloat pan) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setTrackPan(track_index, pan);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetTrackMute(
    JNIEnv *env, jobject thiz, jint track_index, jboolean muted) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setTrackMute(track_index, muted);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetTrackSolo(
    JNIEnv *env, jobject thiz, jint track_index, jboolean soloed) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setTrackSolo(track_index, soloed);
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_groovebox_NativeLib_nGetFxChain(JNIEnv *env, jobject thiz) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine) {
    int chain[18] = {};
    engine->getCore().getFxChain(chain);
    jintArray result = env->NewIntArray(18);
    if (result)
      env->SetIntArrayRegion(result, 0, 18, chain);
    return result;
  }
  return env->NewIntArray(0);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetSlicePosition(
    JNIEnv *env, jobject thiz, jint track_index, jint slice_index,
    jfloat position) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setSlicePosition(track_index, slice_index, position);
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nSetSidechainConfig(JNIEnv *env, jobject thiz,
                                                jint track_index,
                                                jint drum_index) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setSidechainConfig(track_index, drum_index);
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nSetFocusedTrack(JNIEnv *env, jobject thiz, jint trackIndex) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setFocusedTrack(trackIndex);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetChainEnabled(
    JNIEnv *env, jobject thiz, jint track_index, jboolean enabled) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setChainEnabled(track_index, enabled);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetChainLength(
    JNIEnv *env, jobject thiz, jint track_index, jint length) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setChainLength(track_index, length);
}

extern "C" JNIEXPORT void JNICALL Java_com_groovebox_NativeLib_nSetChainSlot(
    JNIEnv *env, jobject thiz, jint track_index, jint slot_index,
    jint lane_index, jobjectArray steps) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (!engine || steps == nullptr)
    return;

  jclass stepClass = env->FindClass("com/groovebox/StepState");
  if (!stepClass || env->ExceptionCheck()) { env->ExceptionClear(); return; }
  jfieldID activeField = env->GetFieldID(stepClass, "active", "Z");
  jfieldID notesField = env->GetFieldID(stepClass, "notes", "Ljava/util/List;");
  jfieldID velocityField = env->GetFieldID(stepClass, "velocity", "F");
  jfieldID ratchetField = env->GetFieldID(stepClass, "ratchet", "I");
  jfieldID punchField = env->GetFieldID(stepClass, "punch", "Z");
  jfieldID probabilityField = env->GetFieldID(stepClass, "probability", "F");
  jfieldID gateField = env->GetFieldID(stepClass, "gate", "F");
  jfieldID skippedField = env->GetFieldID(stepClass, "isSkipped", "Z");
  jfieldID subStepField = env->GetFieldID(stepClass, "subStepOffset", "F");

  jclass listClass = env->FindClass("java/util/List");
  jmethodID sizeMethod = listClass ? env->GetMethodID(listClass, "size", "()I") : nullptr;
  jmethodID getMethod = listClass ? env->GetMethodID(listClass, "get", "(I)Ljava/lang/Object;") : nullptr;

  jclass integerClass = env->FindClass("java/lang/Integer");
  jmethodID intValueMethod = integerClass ? env->GetMethodID(integerClass, "intValue", "()I") : nullptr;

  if (!activeField || !notesField || !velocityField || !ratchetField || !punchField ||
      !probabilityField || !gateField || !skippedField || !subStepField ||
      !sizeMethod || !getMethod || !intValueMethod || env->ExceptionCheck()) {
    env->ExceptionClear();
    if (stepClass) env->DeleteLocalRef(stepClass);
    if (listClass) env->DeleteLocalRef(listClass);
    if (integerClass) env->DeleteLocalRef(integerClass);
    return;
  }

  jsize len = env->GetArrayLength(steps);
  std::vector<Step> stepVec;
  stepVec.reserve(len);

  for (int i = 0; i < len; ++i) {
    jobject stepObj = env->GetObjectArrayElement(steps, i);
    if (!stepObj) continue;
    Step s;
    s.active = env->GetBooleanField(stepObj, activeField);
    s.isSkipped = env->GetBooleanField(stepObj, skippedField);
    s.ratchet = env->GetIntField(stepObj, ratchetField);
    s.punch = env->GetBooleanField(stepObj, punchField);
    s.probability = env->GetFloatField(stepObj, probabilityField);
    s.gate = env->GetFloatField(stepObj, gateField);

    jobject notesList = env->GetObjectField(stepObj, notesField);
    if (notesList) {
      int listSize = env->CallIntMethod(notesList, sizeMethod);
      if (env->ExceptionCheck()) {
        env->ExceptionClear();
        listSize = 0;
      }
      float subStep = env->GetFloatField(stepObj, subStepField);
      float vel = env->GetFloatField(stepObj, velocityField);

      for (int j = 0; j < listSize; ++j) {
        jobject intObj = env->CallObjectMethod(notesList, getMethod, j);
        if (env->ExceptionCheck()) { env->ExceptionClear(); break; }
        if (intObj) {
          int note = env->CallIntMethod(intObj, intValueMethod);
          if (!env->ExceptionCheck()) {
            s.addNote(note, vel, subStep);
          } else {
            env->ExceptionClear();
          }
          env->DeleteLocalRef(intObj);
        }
      }
      env->DeleteLocalRef(notesList);
    }
    stepVec.push_back(std::move(s));
    env->DeleteLocalRef(stepObj);
  }

  env->DeleteLocalRef(stepClass);
  env->DeleteLocalRef(listClass);
  env->DeleteLocalRef(integerClass);

  engine->getCore().setChainSlot(track_index, slot_index, lane_index, stepVec);
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_groovebox_NativeLib_nGetIsPlaying(
    JNIEnv *env, jobject thiz) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    return engine->getCore().getIsPlaying();
  return false;
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_groovebox_NativeLib_nGetIsRecording(
    JNIEnv *env, jobject thiz) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    return engine->getCore().getIsRecording();
  return false;
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_groovebox_NativeLib_nGetIsRecordingSample(
    JNIEnv *env, jobject thiz) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    return engine->getCore().getIsRecordingSample();
  return false;
}

extern "C" JNIEXPORT void JNICALL
Java_com_groovebox_NativeLib_nSetTrackProbability(JNIEnv *env, jobject thiz,
                                                  jint track_index,
                                                  jfloat probability) {
  std::shared_lock<std::shared_mutex> lock(gEngineMutex);
  if (engine)
    engine->getCore().setTrackProbability(track_index, probability);
}
