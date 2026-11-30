# NovaDeck

**Offline Hardware Telemetry, Diagnostics, Storage Treemap & C++17 NDK Benchmark Suite for Android**  
*(Минималистичный брутальный пульт системной диагностики, карты памяти и нативного бенчмарка для Android, вдохновлённый StellarHub)*

---

## Скачать релиз APK (GitHub Releases)

> **Установка и обновление без сноса старой версии!** Все релизы подписываются единым ключом (`io.novadeck.control`), поэтому новая версия устанавливается **прямо поверх старой** с сохранением настроек и истории.

- **[Страница релизов GitHub Releases (`NovaDeck-release.apk` + SHA-256)](https://github.com/RoMaSHia/NovaDeck/releases)**
- **[Скачать последний релиз напрямую (`NovaDeck-release.apk`, ~2.3 МБ, arm64-v8a + armeabi-v7a)](https://github.com/RoMaSHia/NovaDeck/releases/latest/download/NovaDeck-release.apk)**
- **[Зеркало из репозитория (`dist/NovaDeck-release.apk`)](https://github.com/RoMaSHia/NovaDeck/raw/main/dist/NovaDeck-release.apk)**

### Компактное обновление в один тап (In-Place OTA Updater)
Нажмите значок версии **`v1.3.0 ↻`** в верхней панели или кнопку в меню **`ОПЦИИ / CONFIG`**: откроется компактное модальное окно, которое проверит последний релиз на GitHub, скачает APK и запустит установщик **прямо поверх текущей версии** без её удаления.

---

## Возможности (v1.3.0 — Флагманский 3-уровневый Тюнер Ядра + Паритет со StellarHub)

1. **Флагманский модуль `ТЮНЕР` (3-Tier Hardware Bottleneck & Kernel/System Tuner):**
   - **C++17 NDK PSI & Scheduler Jitter Radar:** считывает метрики Linux Pressure Stall Information (`/proc/pressure/cpu`, `/proc/pressure/memory`, `/proc/pressure/io`), замеряет микросекундный джиттер пробуждения потоков ядра (`AVG / P95 / MAX µs`) и латентность DRAM (`ns`), выявляя реальные узкие места (`vm.page-cluster`, запоздалый `kswapd watermark_scale_factor`, троттлинг кластеров CPU, накладные расходы `iostats` накопителя и задержки анимаций).
   - **Уровень 1 (Standard API — без спецправ):** глубокая телеметрия топологии `/proc` и `/sys`, пакетная выгрузка фоновых процессов из автозагрузки, C++ очистка остаточного кэша.
   - **Уровень 2 (ADB / Shizuku / `WRITE_SECURE_SETTINGS` — без Root):** субкадровое ускорение анимаций (`0.25x` / `0.5x`), принудительная активация `cached_apps_freezer`, снятие лимитов `max_phantom_processes`, фиксация максимальной герцовки экрана (`90/120/144 Гц`), компиляция приложений `cmd package compile -m speed-profile` + встроенный **Генератор готового `.sh` скрипта для ADB / Shizuku / LADB / Termux**.
   - **Уровень 3 (Root / Magisk / KernelSU — `sysfs` & `procfs`):** покластерное управление CPU (`LITTLE / BIG / PRIME`), выбор `scaling_governor` и `schedutil up/down_rate_limit_us`, **Эко-андерклокинг (82% потолок частоты Big/Prime ядер — снижает до ~35% динамического тепловыделения $P \propto C \cdot V^2 \cdot f$)**, управление уровнями мощности GPU (`kgsl` / `devfreq`), настройка виртуальной памяти (`swappiness`, `page-cluster=0` для 4 КБ ZRAM, `watermark_scale_factor`, `vfs_cache_pressure`) и очередей I/O (`kyber` / `mq-deadline`, `read_ahead_kb`, `iostats=0`, `rq_affinity=2`).
   - **Защита от «кирпича» и бутлупа (`novadeck_stock_vault.json`):** только runtime-изменения без модификации `/system` или `/vendor`, автоматический бэкап заводских значений перед первым изменением и **мгновенный откат в 1 клик (`ВЕРНУТЬ ЗАВОДСКИЕ НАСТРОЙКИ`)**.
2. **Навигация свайпами влево/вправо:** все 8 главных модулей и внутренние вкладки переключаются плавным свайпом (`HorizontalPager`).
3. **Пульт (Home) + Умный Оптимизатор и Советник:**
   - Полная диагностика устройства с вердиктом **«Что не так»** и **«Что сделать»** (нагрузка ОЗУ, автозагрузка, мусор, ненужные приложения, галочки отправки телеметрии, нагрев, узкие места ядра) + кнопка **«ОПТИМИЗИРОВАТЬ ВСЁ»**.
   - Паспорт смартфона, кликабельные показатели **Right Now** и матрица **Компонентов**.
4. **Монитор (5 вкладок + `LIVE / ПАУЗА`):**
   - **CPU**, **GPU/Экран** (FPS через `Choreographer`), **ОЗУ/Процессы**, **Сеть/Пинг** (C++ TCP-пинг `1.1.1.1:443` / `8.8.8.8:53`), **Батарея**.
5. **Память (Storage Checker + Super Optimizer):**
   - Многопоточный C++17 сканер + MediaStore, интерактивная **Squarified Treemap**, **Папки**, **Крупные файлы**, **Дубликаты (FNV-1a)** и **Оптимизатор**.
6. **Приложения (5 вкладок):**
   - Реальные иконки, **Польз.**, **Системные**, **Автозагрузка** (`RECEIVE_BOOT_COMPLETED` + остановка в ОЗУ), **Ненужные по мнению телефона** (OEM-блоат, давно не используемые, рекламные трекеры в автозапуске), **Остатки/APK**, экспорт и шаринг APK.
7. **Тесты железа и датчиков (4 вкладки):**
   - Битые пиксели, градиент/OLED, 120 Гц движение, 10-точечный мультитач с замером Гц, противофаза/свип/белый шум, микрофон, вибро, фонарик, тест кнопок и геймпада, `Camera2`, 6 датчиков 60 Гц + барометр.
8. **Защита и Приватность (4 вкладки):**
   - **Система** (шифрование, Root/Magisk, SELinux, ADB, VPN, Proxy, User CA), **Открытые порты** (`/proc/net/*`), **Отправка данных** (аудит галочек фонового сканирования Wi-Fi/BLE, отправки диагностики, читателей уведомлений/экрана, трекеров `AD_ID` и OEM-аналитики) и **Права**.
9. **Бенчмарк и троттлинг (3 вкладки):**
   - C++17 ALU, NEON FMA, SHA-256, LZ-сжатие, RAM Read/Write/Copy GB/s, латентность DRAM, Storage I/O, сравнение с SoC и 15с/30с/60с троттлинг-стресс тест.

---

## English Summary

- **GitHub Releases:** Download [`NovaDeck-release.apk`](https://github.com/RoMaSHia/NovaDeck/releases/latest/download/NovaDeck-release.apk) from [Releases](https://github.com/RoMaSHia/NovaDeck/releases) (~2.3 MB, `arm64-v8a` + `armeabi-v7a`, unified signing key for seamless in-place updates).
- **Build locally:** `./gradlew assembleDebug assembleRelease`
