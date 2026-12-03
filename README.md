# Vokadr

[![Build APK](https://github.com/rendysmith/Vokadr/actions/workflows/build.yml/badge.svg)](https://github.com/rendysmith/Vokadr/actions/workflows/build.yml)

Android-редактор вертикальных видео (9:16) для роликов «говорящая голова»:
шумоподавление голоса, автоматическое удаление пауз (jump cut), обрезка/разрез/порядок клипов, экспорт MP4.

*English summary: Android vertical video editor with RNNoise voice cleanup, automatic pause removal, basic timeline editing and H.264/AAC export. Built entirely in GitHub Actions.*

## Скачать APK

**[⬇ Vokadr.apk — последняя сборка](https://github.com/rendysmith/Vokadr/releases/download/latest/Vokadr.apk)**
(страница релиза: [Releases → latest](https://github.com/rendysmith/Vokadr/releases/tag/latest)). Файл обновляется после каждой успешной сборки в `main`.
Если заданы секреты подписи, рядом появляется `Vokadr-signed.apk`.

## Как скачать APK из Actions (запасной вариант)

1. Откройте вкладку **Actions** репозитория → workflow **Build APK**.
2. Выберите последний зелёный запуск.
3. Внизу в разделе **Artifacts** скачайте **Vokadr-debug-apk** (zip), распакуйте и установите `app-debug.apk`
   (на телефоне нужно разрешить установку из неизвестных источников).

Подписанный релизный APK (**Vokadr-release-apk**) собирается, только если в
*Settings → Secrets and variables → Actions* заданы секреты:
`KEYSTORE_BASE64` (keystore в base64: `base64 -w0 my.jks`), `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.
Без них этот шаг пропускается.

## Возможности (Stage 1)

| Инструмент | Что делает |
|---|---|
| **Добавить** | Импорт видео через системный Photo Picker (без доступа ко всей памяти) |
| **Чистый голос** | Шумоподавление RNNoise (NDK/JNI), запасной движок на Kotlin (спектральный гейт/Wiener). Сила, сравнение «До/После» |
| **Без пауз** | Поиск пауз по очищенному звуку (окна 20 мс, порог dB, мин. пауза, запас), вырезанные зоны подсвечены, тап — вернуть. Микрозатухания 15 мс, опциональный punch-in zoom 110 % |
| **Разрез / Границы / Порядок / Убрать** | Монтаж клипов |
| **Темп / Громкость** | Скорость 0.25–3× и громкость 0–200 % для клипа |
| **Собрать** | MP4 H.264 + AAC, 720p/1080p, 30 fps, сохраняется в `Movies/Vokadr`, прогресс и отмена |

## Сборка локально

Нужны JDK 17+, Android SDK (platform 35), NDK 27.2.12479018 и CMake 3.22.1.

```bash
./gradlew assembleDebug
```

Тесты чистой логики (без Android SDK):

```bash
./gradlew -PcoreOnly :core:test
```

## Архитектура

```
core/  (чистый Kotlin, JUnit)
  Timeline.kt         модель: Clip, Cut, Segment, операции монтажа, отображение времени
  RangeMath.kt        объединение/вычитание отрезков
  SilenceDetector.kt  RMS по окнам 20 мс → вырезы с отступами
  AudioMath.kt        PCM, downmix/upmix, windowed-sinc ресемплер, затухания
  Denoise.kt          интерфейс FrameDenoiser (48 кГц, 480 сэмплов) + Kotlin спектральный гейт, FFT
app/
  audio/   RnNoise (JNI), AudioDecoder (MediaCodec, потоково), AudioAnalysis, Media3 AudioProcessor'ы
  export/  ExportPlanner (Timeline → Media3 Composition), Exporter (Transformer → MediaStore)
  media/   метаданные и миниатюры
  ui/      Compose: EditorScreen, TimelineView, ToolPanels; EditorViewModel (MVVM)
  cpp/     RNNoise + JNI мост, CMake
```

Порядок обработки звука: **шумодав → поиск пауз**. При экспорте каждый сохранённый кусок клипа — отдельный
`EditedMediaItem`; цепочка звука: → моно → 48 кГц (+скорость) → RNNoise → стерео → громкость и затухания.

Будущие этапы: GPU-фильтры и LUT (через `ExportPlanner.videoEffects`), маски, текст, бьюти, субтитры.

## Ограничения и что не проверено

- Приложение собрано и проверено юнит-тестами в CI, но **не тестировалось на реальных устройствах**.
- Проект не сохраняется между запусками (живёт, пока открыт экран редактора).
- Экспорт идёт, пока приложение открыто (нет foreground-сервиса).
- В превью громкость выше 100 % не слышна (ограничение плеера); в экспорте применяется.
- Шумодав добавляет ~10–30 мс задержки звука; удаление пауз делает затухания на стыках, а не настоящий кроссфейд.
- Звук с более чем 2 каналами при включённом шумодаве не поддерживается.
- Авто-кадрирование по лицу (ML Kit) пока не реализовано.

## Лицензии

См. [NOTICE](NOTICE).
