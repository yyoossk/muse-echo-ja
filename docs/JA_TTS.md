# 日本語 TTS について / About Japanese TTS

The built-in voice (MeloTTS via sherpa-onnx) was removed in December 2026 because its Japanese readings were incorrect on real hardware.

Speech now uses the device's system TTS engine only.

On a device whose system engine has no Japanese voice, replies are shown as captions only.

内蔵音声（sherpa-onnx による MeloTTS）は、日本語の読みが実機で正しくなかったため、2026年12月に削除しました。

読み上げは、端末のシステム TTS エンジンだけで行います。

システムのエンジンに日本語の音声が無い端末では、返事は字幕のみの表示になります。
