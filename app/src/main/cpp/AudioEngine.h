#pragma once

#include <oboe/Oboe.h>
#include <memory>
#include <mutex>
#include <vector>
#include <atomic>
#include "SoundBank.h"

struct ActiveVoice {
    int soundId = -1;
    double position = 0.0;  // fractional position for resampling
    double playbackRate = 1.0; // sourceSampleRate / outputSampleRate
    float volumeL = 1.0f;
    float volumeR = 1.0f;
    int loopCount = 0;     // 0=one-shot, -1=infinite, >0=remaining loops
    bool active = false;
    int stopKey = 0;       // unique key for stop tracking
};

class AudioEngine : public oboe::AudioStreamDataCallback,
                    public oboe::AudioStreamErrorCallback {
public:
    static constexpr int MAX_VOICES = 64;

    AudioEngine();
    ~AudioEngine();

    bool start();
    void stop();

    // Load a decoded PCM buffer, returns soundId
    int loadSound(std::vector<int16_t>&& data, int numFrames, int channels, int sampleRate);

    // Unload a sound by ID
    void unloadSound(int soundId);

    // Unload all sounds
    void unloadAll();

    // Play a sound, returns a stopKey for later stopping
    int play(int soundId, float volumeL, float volumeR, int loop);

    // Stop a specific voice by stopKey
    void stopVoice(int stopKey);

    void stopAllVoices();

    // 0 while no output is open. Otherwise a number that stays the same for as long as the output
    // does, also across stop() and start() on the same device; losing the output changes it.
    int outputToken() const { return open_.load() ? route_.load() : 0; }

    // Oboe callback
    oboe::DataCallbackResult onAudioReady(
        oboe::AudioStream* stream,
        void* audioData,
        int32_t numFrames) override;

    // Runs on an Oboe thread after a disconnected stream (headphones unplugged, Bluetooth
    // switch) has been closed; reopens on the new default device.
    void onErrorAfterClose(oboe::AudioStream* stream, oboe::Result error) override;

private:
    bool openStreamLocked();
    void stopLocked();

    // start()/stop() arrive from different threads (loader on IO, ViewModel teardown on main);
    // openStream() writes stream_ in place, so an unguarded concurrent reset corrupts it.
    std::mutex streamMutex_;
    std::shared_ptr<oboe::AudioStream> stream_;
    std::mutex voiceMutex_;
    ActiveVoice voices_[MAX_VOICES];
    SoundBank soundBank_;
    std::atomic<int> nextStopKey_{1};
    std::atomic<bool> stopping_{false};
    std::atomic<int> outputSampleRate_{48000};
    std::atomic<bool> open_{false};
    std::atomic<int> route_{1};
    int32_t deviceId_ = oboe::kUnspecified; // of the last opened stream, guarded by streamMutex_
};
