// SoLoud C API functions Memoria's soloud.dll has beyond FFNx's fork: loop start/end points and
// the 6-channel pan call.
#include "soloud.h"
// WavStreamInstance::mParent is private in SoLoud (implicitly): this file reaches it on purpose
#define class struct
#include "soloud_wavstream.h"
#undef class
using namespace SoLoud;

extern "C" {
// Memoria sets a loop region only on the music and effects that loop, and never calls setLooping:
// in its soloud.dll the loop start also makes the voice loop. Without that the music played once
// and stopped (a field's track went silent after a minute or two: GitHub issue 16).
__attribute__((visibility("default"))) void Soloud_setLoopStartPoint(void *s, unsigned int h, double t) {
    ((Soloud *)s)->setLoopPoint(h, t);
    ((Soloud *)s)->setLooping(h, true);
}

__attribute__((visibility("default"))) void Soloud_setLoopEndPoint(void *s, unsigned int h, double t) {
    auto *so = (Soloud *)s;
    so->lockAudioMutex_internal();
    int ch = so->getVoiceFromHandle_internal(h);
    if (ch >= 0 && so->mVoice[ch]) {
        // a voice's loop end lives on its WavStream source (one voice per stream in Memoria)
        auto *inst = dynamic_cast<WavStreamInstance *>(so->mVoice[ch]);
        if (inst) inst->mParent->mLoopEnd = t;
    }
    so->unlockAudioMutex_internal();
}

// 1 while a voice fades out to a scheduled stop (Memoria's SoundCtrl_Stop): Compat.CreateSound
__attribute__((visibility("default"))) int ff9_voice_stopping(void *s, unsigned int h) {
    auto *so = (Soloud *)s;
    so->lockAudioMutex_internal();
    int ch = so->getVoiceFromHandle_internal(h);
    int stopping = ch >= 0 && so->mVoice[ch] && so->mVoice[ch]->mStopScheduler.mActive != 0;
    so->unlockAudioMutex_internal();
    return stopping;
}

// How many voices SoLoud mixes at once. Its default is 16, and past that it drops the quietest ones
// until a louder one ends: in a battle effect with many sounds that was the music (GitHub issue 108).
__attribute__((visibility("default"))) void ff9_voice_limit(void *s, int n) { ((Soloud *)s)->setMaxActiveVoiceCount((unsigned)n); }

// tests (MusicTrace): voices playing, and 1 if this one is among those mixed
__attribute__((visibility("default"))) int ff9_voice_mixed(void *s, unsigned int h, int *playing, int *mixed) {
    auto *so = (Soloud *)s;
    so->lockAudioMutex_internal();
    int ch = so->getVoiceFromHandle_internal(h), in = 0;
    *playing = 0;
    for (unsigned i = 0; i < so->mHighestVoice; i++)
        if (so->mVoice[i] && !(so->mVoice[i]->mFlags & (AudioSourceInstance::INAUDIBLE | AudioSourceInstance::PAUSED))) ++*playing;
    *mixed = (int)so->mActiveVoiceCount;
    for (unsigned i = 0; i < so->mActiveVoiceCount; i++) if ((int)so->mActiveVoice[i] == ch) in = 1;
    so->unlockAudioMutex_internal();
    return in;
}

__attribute__((visibility("default"))) void WavStream_setLoopStartPoint(void *w, double t) { ((WavStream *)w)->setLoopPoint(t); }
__attribute__((visibility("default"))) double WavStream_getLoopStartPoint(void *w) { return ((WavStream *)w)->getLoopPoint(); }
__attribute__((visibility("default"))) void WavStream_setLoopEndPoint(void *w, double t) { ((WavStream *)w)->mLoopEnd = t; }
__attribute__((visibility("default"))) double WavStream_getLoopEndPoint(void *w) { return ((WavStream *)w)->mLoopEnd; }

__attribute__((visibility("default"))) void Soloud_setPanAbsoluteEx(void *s, unsigned int h, float l, float r, float lb, float rb, float c, float sw) {
    ((Soloud *)s)->setPanAbsolute(h, l, r);
}
}
