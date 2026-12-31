# MPEG frames read by the app

Generated 0.3 s tones (a 440 Hz sine on the left, pink noise on the right; the mono file is the sine
alone) for `MpegAudioTrack`, `MpegPacketSource` and their device test. FFmpeg 8 with libmp3lame:

```sh
G="-f lavfi -i sine=frequency=440:sample_rate=44100:duration=0.3 \
  -f lavfi -i anoisesrc=color=pink:sample_rate=44100:duration=0.3:amplitude=0.2:seed=7 \
  -filter_complex [0][1]amerge=inputs=2[a] -map [a] -map_metadata -1 -fflags +bitexact \
  -flags:a +bitexact -c:a libmp3lame -b:a 128k -ar 44100 -ac 2"
ffmpeg $G -write_xing 1 -id3v2_version 0 info.mp3
ffmpeg $G -write_xing 0 -id3v2_version 0 plain.mp3
ffmpeg $G -metadata title=tone -write_xing 0 -id3v2_version 3 id3-plain.mp3
ffmpeg -f lavfi -i sine=frequency=440:sample_rate=22050:duration=0.3 -map_metadata -1 \
  -fflags +bitexact -flags:a +bitexact -c:a libmp3lame -b:a 32k -ar 22050 -ac 1 \
  -write_xing 1 -id3v2_version 0 info-22050-mono.mp3
```

- `plain.mp3`: 13 frames of 128 kbit/s MPEG-1 layer III, the first 417 bytes, the rest 418.
- `id3-plain.mp3`: the same frames after a 36-byte ID3v2.3 tag.
- `info.mp3`: a 417-byte Info frame (LAME delay 576, padding 1170), then the 13 frames.
- `info-22050-mono.mp3`: a 182-byte 56 kbit/s Info frame (LAME delay 576, padding 873), then 14
  frames of 32 kbit/s MPEG-2 layer III, mono, 22,050 Hz.
- `info-colon.mp3`: `info.mp3` with byte 16 set to `:` (0x3a) and byte 18 to `=` (0x3d), inside the
  Info frame's zeroed side information. The MIDI extractor of a Galaxy S22+
  (Android 16) and of Google's Android 17 emulator claims a file with a `:` and, two bytes on, a `=`
  within about its first 32 bytes, and reports no track.

SHA-256:

```
834092e2c65ab189cf80467ee3e49ab2cebe75b83c54c23119881b6f7f5f8983  id3-plain.mp3
bc4f1cce8ee62f0fac76aaff0930816cc8b02e9bbe2aa937d0f1f9f000d143f0  info-22050-mono.mp3
e1fb0df124c6a22054593bf90b4c0f75dbe4e122f9d76c5be94e7c91c840053f  info-colon.mp3
f314e64ff65497d0d52dad2de95997e1c2a24bb385ae67db6fca5e44db25b329  info.mp3
f73bdcfaa23196605dfa72dac4c2649664187912dccee30c97feea9d6757a6a5  plain.mp3
```
