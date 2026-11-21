#ifndef WAV_FILE_UTILS_H
#define WAV_FILE_UTILS_H

#include <algorithm>
#include <cstdint>
#include <cstring>
#include <fstream>
#include <string>
#include <vector>

namespace WavFileUtils {

struct WavHeader {
  char riff[4] = {'R', 'I', 'F', 'F'};
  uint32_t fileSize;
  char wave[4] = {'W', 'A', 'V', 'E'};
  char fmt[4] = {'f', 'm', 't', ' '};
  uint32_t fmtSize = 16;
  uint16_t audioFormat = 1; // PCM
  uint16_t numChannels;
  uint32_t sampleRate;
  uint32_t byteRate;
  uint16_t blockAlign;
  uint16_t bitsPerSample;
  char data[4] = {'d', 'a', 't', 'a'};
  uint32_t dataSize;
};

struct SliceChunk {
  char id[4] = {'s', 'l', 'c', 'e'};
  uint32_t size;
  uint32_t numSlices;
  // Followed by float slicePoints[numSlices]
};

inline void writeWav(const std::string &path, const std::vector<float> &data,
                     int sampleRate, int numChannels,
                     const std::vector<float> &slices) {
  std::ofstream file(path, std::ios::binary);
  if (!file.is_open())
    return;

  uint32_t safeSampleRate = static_cast<uint32_t>(std::max(1, sampleRate));
  uint16_t safeChannels = static_cast<uint16_t>(std::max(1, numChannels));
  uint32_t dataSize = static_cast<uint32_t>(data.size() * sizeof(int16_t));
  uint32_t sliceDataSize =
      static_cast<uint32_t>(sizeof(uint32_t) + slices.size() * sizeof(float));
  uint32_t sliceChunkSize = slices.empty() ? 0 : (8 + sliceDataSize);

  WavHeader header;
  header.numChannels = safeChannels;
  header.sampleRate = safeSampleRate;
  header.bitsPerSample = 16;
  header.byteRate = safeSampleRate * safeChannels * 2;
  header.blockAlign = safeChannels * 2;
  header.dataSize = dataSize;
  header.fileSize = 36 + dataSize + sliceChunkSize;

  file.write(reinterpret_cast<const char *>(&header), sizeof(WavHeader));

  // Buffered float -> int16 write
  constexpr size_t kChunkSamples = 4096;
  int16_t pcmBuf[kChunkSamples];
  size_t offset = 0;
  while (offset < data.size()) {
    size_t count = std::min(kChunkSamples, data.size() - offset);
    for (size_t i = 0; i < count; ++i) {
      float clamped = std::max(-1.0f, std::min(1.0f, data[offset + i]));
      pcmBuf[i] = static_cast<int16_t>(clamped * 32767.0f);
    }
    file.write(reinterpret_cast<const char *>(pcmBuf), count * sizeof(int16_t));
    offset += count;
  }

  if (!slices.empty()) {
    SliceChunk sc;
    sc.size = sliceDataSize;
    sc.numSlices = static_cast<uint32_t>(slices.size());
    file.write(sc.id, 4);
    file.write(reinterpret_cast<const char *>(&sc.size), 4);
    file.write(reinterpret_cast<const char *>(&sc.numSlices), 4);
    file.write(reinterpret_cast<const char *>(slices.data()),
               slices.size() * sizeof(float));
  }

  file.close();
}

inline bool loadWav(const std::string &path, std::vector<float> &outData,
                    int &outSampleRate, int &outNumChannels,
                    std::vector<float> &outSlices) {
  outData.clear();
  outSlices.clear();
  std::ifstream file(path, std::ios::binary);
  if (!file.is_open())
    return false;

  char riffHeader[12];
  if (!file.read(riffHeader, 12))
    return false;

  if (std::strncmp(riffHeader, "RIFF", 4) != 0 ||
      std::strncmp(riffHeader + 8, "WAVE", 4) != 0) {
    return false;
  }

  constexpr uint32_t kMaxChunkBytes = 256u * 1024u * 1024u;
  constexpr uint32_t kMaxSlices = 4096u;

  uint32_t chunkId = 0, chunkSize = 0;
  bool foundFmt = false;
  bool foundData = false;
  uint16_t audioFormat = 1;
  uint16_t bitsPerSample = 16;

  while (file.read(reinterpret_cast<char *>(&chunkId), 4) &&
         file.read(reinterpret_cast<char *>(&chunkSize), 4)) {
    if (chunkSize > kMaxChunkBytes)
      return false;

    char id[5];
    std::memcpy(id, &chunkId, 4);
    id[4] = '\0';

    if (std::strncmp(id, "fmt ", 4) == 0) {
      if (chunkSize >= 16) {
        uint16_t fmtTag = 0, channels = 0, bits = 0;
        uint32_t sRate = 0;
        uint16_t blockAlign = 0;
        uint32_t byteRate = 0;
        file.read(reinterpret_cast<char *>(&fmtTag), 2);
        file.read(reinterpret_cast<char *>(&channels), 2);
        file.read(reinterpret_cast<char *>(&sRate), 4);
        file.read(reinterpret_cast<char *>(&byteRate), 4);
        file.read(reinterpret_cast<char *>(&blockAlign), 2);
        file.read(reinterpret_cast<char *>(&bits), 2);
        if (!file)
          return false;
        if (fmtTag == 0xFFFE && chunkSize >= 26) {
          file.ignore(8); // cbSize (2), validBits (2), channelMask (4)
          uint16_t subFmt = 0;
          file.read(reinterpret_cast<char *>(&subFmt), 2);
          if (!file)
            return false;
          fmtTag = subFmt;
          if (chunkSize > 26)
            file.ignore(chunkSize - 26);
        } else if (chunkSize > 16) {
          file.ignore(chunkSize - 16);
        }
        if (fmtTag != 1 && fmtTag != 3)
          return false;
        if (channels == 0 || sRate == 0)
          return false;

        outNumChannels = static_cast<int>(channels);
        outSampleRate = static_cast<int>(sRate);
        audioFormat = fmtTag;
        bitsPerSample = bits;
        foundFmt = true;
      } else {
        file.ignore(chunkSize);
      }
    } else if (std::strncmp(id, "data", 4) == 0) {
      if (!foundFmt) {
        file.ignore(chunkSize);
      } else {
        foundData = true;
        if (audioFormat == 1 && bitsPerSample == 8) {
          size_t numSamples = chunkSize;
          outData.resize(numSamples);
          std::vector<uint8_t> raw(numSamples);
          if (!file.read(reinterpret_cast<char *>(raw.data()), chunkSize))
            return false;
          for (size_t i = 0; i < numSamples; ++i) {
            outData[i] = (static_cast<int>(raw[i]) - 128) / 128.0f;
          }
        } else if (audioFormat == 1 && bitsPerSample == 16) {
          size_t numSamples = chunkSize / 2;
          outData.resize(numSamples);
          std::vector<int16_t> raw(numSamples);
          if (!file.read(reinterpret_cast<char *>(raw.data()), numSamples * 2))
            return false;
          if (chunkSize & 1)
            file.ignore(1); // consume remaining odd byte within data chunkSize
          for (size_t i = 0; i < numSamples; ++i) {
            outData[i] = static_cast<float>(raw[i]) / 32768.0f;
          }
        } else if (audioFormat == 1 && bitsPerSample == 24) {
          size_t numSamples = chunkSize / 3;
          outData.resize(numSamples);
          std::vector<uint8_t> raw(numSamples * 3);
          if (!file.read(reinterpret_cast<char *>(raw.data()), numSamples * 3))
            return false;
          size_t rem = chunkSize - numSamples * 3;
          if (rem > 0)
            file.ignore(rem);
          for (size_t i = 0; i < numSamples; ++i) {
            int32_t v = (static_cast<int32_t>(raw[i * 3]) << 8) |
                        (static_cast<int32_t>(raw[i * 3 + 1]) << 16) |
                        (static_cast<int32_t>(raw[i * 3 + 2]) << 24);
            outData[i] = static_cast<float>(v >> 8) / 8388608.0f;
          }
        } else if (audioFormat == 1 && bitsPerSample == 32) {
          size_t numSamples = chunkSize / 4;
          outData.resize(numSamples);
          std::vector<int32_t> raw(numSamples);
          if (!file.read(reinterpret_cast<char *>(raw.data()), numSamples * 4))
            return false;
          size_t rem = chunkSize - numSamples * 4;
          if (rem > 0)
            file.ignore(rem);
          for (size_t i = 0; i < numSamples; ++i) {
            outData[i] = static_cast<float>(raw[i]) / 2147483648.0f;
          }
        } else if (audioFormat == 3 && bitsPerSample == 32) {
          size_t numSamples = chunkSize / 4;
          outData.resize(numSamples);
          if (!file.read(reinterpret_cast<char *>(outData.data()),
                         numSamples * 4))
            return false;
          size_t rem = chunkSize - numSamples * 4;
          if (rem > 0)
            file.ignore(rem);
        } else {
          return false;
        }
      }
    } else if (std::strncmp(id, "slce", 4) == 0) {
      if (chunkSize >= 4) {
        uint32_t numSlices = 0;
        if (!file.read(reinterpret_cast<char *>(&numSlices), 4))
          return false;
        uint32_t maxByChunk = (chunkSize - 4) / sizeof(float);
        uint32_t safeSlices = std::min({numSlices, maxByChunk, kMaxSlices});
        outSlices.resize(safeSlices);
        if (safeSlices > 0 &&
            !file.read(reinterpret_cast<char *>(outSlices.data()),
                       safeSlices * sizeof(float)))
          return false;
        uint32_t consumed = 4 + safeSlices * static_cast<uint32_t>(sizeof(float));
        if (chunkSize > consumed)
          file.ignore(chunkSize - consumed);
      } else {
        file.ignore(chunkSize);
      }
    } else {
      file.ignore(chunkSize);
    }

    if (!file)
      break;
    if (chunkSize & 1) {
      file.ignore(1);
    }
  }
  return foundData;
}
} // namespace WavFileUtils

#endif // WAV_FILE_UTILS_H
