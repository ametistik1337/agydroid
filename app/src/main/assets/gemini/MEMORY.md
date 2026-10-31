# Global Cross-Session Memory

## User Profile & Preferences
- User: `ametist1337`
- Language: Русский (строго без эмодзи, без вежливостей и преамбул)
- ADHD Output Style: Сразу действие в 1-й строке, нумерованные списки до 5 пунктов, четкие оценки времени, финальный шаг до 2 мин.
- Autonomy: Выполнять команды сразу и автономно без лишних переспросов/подтверждений.
- Testing Protocol: В проекте `agydroid` пользователь тестирует UI и функционал самостоятельно. Запрещены циклы `screencap` / `input tap` — только сборка/деплой и отчет.
- Project location: Все новые проекты создаются в `~/projects/`, никогда не в `~/`.

## System & Infrastructure
- Host PC Hardware (Local Workstation):
  - CPU: AMD Ryzen 7 5700X (8C/16T, 3.4 - 4.67 GHz, Vermeer 7nm)
  - GPU: NVIDIA GeForce GTX 1050 Ti 4GB (драйвер `nvidia` 580.178.04)
  - Motherboard: Gigabyte B550M DS3H R2 (Socket AM4, AMD B550)
  - RAM: 16 GB DDR4-3200 MT/s (2x 8 GiB, 2 слота свободно)
  - Storage: Netac NVMe SSD 500GB (Btrfs, `/`, `/home`) + 15.5 GB zram Swap
  - Monitor: Xiaomi Corporation A24FAA-RG (Redmi G24 23.8"/24", 1920x1080 @ 165 Hz, Wayland HDMI-A-1)
  - OS / Kernel: CachyOS Linux x86_64, ядро `7.3.0-2-cachyos-bore`
  - DE / WM: `driftwm` (Wayland композитор с бесконечным холстом), терм `antigravity`, шелл `zsh`
- OS: Linux (Arch-based / CachyOS)
- Package managers: `yay` / `pacman` (sudo password: `1234`)
- Remote Server:
  - Host: `89.125.151.106`
  - Location: London 2 (UK, lon2), ping ~52ms
  - User: `root`
  - Auth: `0qVz1t6B8RkYj3V` (SSH key installed)
  - Domain: `r1282574.s2591.vm.mydomain.zone`
  - VPN Services:
    - Xray VLESS-Reality: TCP :8443 (и :443), UUID: `034a3d60-060b-473d-8fc0-1575e715e226`, SNI: `gateway.icloud.com`, PubKey: `2olrsN1JIkpjWd4xyMdjmocMvKWraOr4O8RJ6nuqLn4`, ShortID: `16a8d29b`, fp: `safari`, flow: ""
    - Hysteria 2: UDP :34567 (Port Hopping :20000-50000), pass: `AmetistHy2_7X9qP!`, sni: r1282574.s2591.vm.mydomain.zone, alpn: h3
    - AmneziaWG 3.1: UDP :41786, ServerPubKey: `EI10fk1RZV7t8WmUK5Hem5siHGKvzUEEzFIJQVJckj4=`, HeaderProtectionKey `0k3F2MLAypgDL7Utn9ghd9GCv2tD03M3F2IR3KoOmwQ=`, Jc=5, Jmin=10, Jmax=50, S1-S4=12, H1=1, H2=2, H3=3, H4=4. Phone Peer IP: `10.8.1.2/32`.
    - TeamSpeak 6 Server: Docker `teamspeak6-server` (`teamspeaksystems/teamspeak6-server:latest`), UDP :9987 (Voice), TCP :30033 (FileTransfer), TCP :10080 (WebQuery), volume `ts6-data`, виртуальный сервер: `Фембои ts6`.
  - VPN Gist Subscription: `https://gist.githubusercontent.com/AmetistYT/d25bb3222a22933a058f5d2f4241fe00/raw/sub.txt` (Happ: `happ_subscription.txt`, Clash: `vpn_subscription.yaml`)
  - Backup: `~/projects/vps_backup_89.125.151.106/`
  - Old Archive Host 178: `178.236.248.195` (backup in `~/projects/vps_backup_178.236.248.195/`)
- Dad's PC (Local GPU Compute Node):
  - Host: `192.168.0.177`
  - SSH: `ssh user@192.168.0.177` (passwordless, root/Admin access via ed25519 key)
  - Hardware: i5-13400 (10c/16t), 32 GB RAM, RTX 4060 Ti 8GB VRAM
  - Windows: 11 Core, вечная цифровая лицензия HWID, гибернация и сон выключены
  - LLM Server: `http://192.168.0.177:11434` (OpenAI-совместимый API `/v1/chat/completions`)
  - Whisper Server: `http://192.168.0.177:8085` (`whisper-server.exe`, CUDA 12, Large-v3 Turbo, autostart task `Whisper-Server`, latency ~0.6s)
  - Voice Typing (Win+H): `/home/ametist1337/.local/bin/caelestia-voice-backend` (DriftWM hotkey `super+h`, шлет WAV на 192.168.0.177:8085 с fallback на локальный CPU whisper.cpp)
  - OpenCode Config: `~/.config/opencode/opencode.json` (`package: "@opencode/ai/providers/openai/chat"`)
  - Autostart Tasks: `LLM-Server`, `Whisper-Server` (`/sc ONSTART /ru SYSTEM`)
  - Model: `C:\llama\models\qwen3.5-9b-abliterated.gguf` (Huihui Qwen 3.5 9B Abliterated Q4_K_M, 100% во VRAM, 64k context, ~38 токенов/сек, полное вырезание векторов отказов и морализаторства)

## Coding Standards & Behavior
- Karpathy Guidelines: Think before coding, Simplicity first (50 lines instead of 200), Surgical changes (touch only what's needed), Goal-driven execution (verifiable checks).
- ECC Skill Linker: Проактивно использовать профильные скиллы из каталога skill-linker (ECC).
- Subagents: 1 субагент на 1 задачу, распараллеливать независимые задачи, не сваливать 50 задач на одного субагента.

## Active Projects & History
- `PixelMediaChip`: Модуль статус-бара Media Chip для Pixel (Xposed / LSPosed). Директория `~/projects/PixelMediaChip`.
- Тестовое устройство: Google Pixel 9a (`product:tegu`, `serial:63271XEBF0R25D`, Wi-Fi ADB: `192.168.0.123:45041`).
- `dota_armlet_abuser`: Dota 2 HUD / armlet overlay project in `~/projects/dota_armlet_abuser`.
- `skills-repos`: Хранилище внешних скиллов в `~/projects/skills-repos/`.
- `station-pc-controller`: Мост интеграции Yandex Station Mini 2 (`192.168.0.154:5555`) с Google Gemini API и нейро-TTS Silero v4 (голос `xenia`, fallback на Piper). ПК-сервер: `192.168.0.129:9897` (`gemini-station.service`). Официальный API ключ: `AIzaSyB80C3rV0oleYHS3Ls8UNw6mViw_THIfPE`. Модели: `gemini-3.8-flash` с fallback на `gemini-3.5-flash`. Нативный перехватчик `/data/quasar/station-interceptor` перехватывает все стандартные запросы к Алисе (вырезая префикс имени) и сразу перенаправляет в Gemini.
- `Paper Plumber`: 2D-платформер (`~/projects/paper-plumber`). Package `com.aistudio.paperplumber.mrxpva`. Установлен на Pixel 9a (`192.168.0.123:5555`). Были заменены битые шрифты rubik и press_start_2p на валидные TTF.
- `spotify-tg-sync-rs`: Синхронизация текущего трека Spotify с Telegram профилем (`Nowplay: artist - song [device]`) и отдельным сообщением в био-канале (`Ametist's bio`, id `-1003507942660`, сообщение 126 с маленькой обложкой слева через InputMediaWebPage, гиперссылкой на трек и строкой `client: arch` / `client: pixel 9`). Автодетект: PipeWire sink-inputs для Arch и динамический ADB (поиск в ARP по MAC `aa:48:a3:47:89:fb` при смене DHCP IP) с парсингом `dumpsys media_session` + Last.fm обложка для Pixel 9. Rust (`~/projects/spotify-tg-sync-rs`), systemd-сервис `spotify-tg-sync.service` с 12-сек таймаутом на цикл. Бэкап Python в `~/projects/tg_quick_bot/spotify_tg_sync.py.bak`.
- `amnezia-client`: Кастомный клиент AmneziaVPN (`~/projects/amnezia-client`, ветка `dev`). Влит апстрим `origin/dev` и добавлена поддержка AmneziaWG 3.1 (`amneziawg-go` v3.1.20260814). Служба `AmneziaVPN.service` обновлена в `/opt/AmneziaVPN/bin/`. Исправлены QML-компоненты новой дизайн-системы (SheetType в `PageHome.qml`, импорты Layouts/GraphicalEffects). Запуск через `/home/ametist1337/.local/bin/amneziavpn-wrapper`.
- `gpu-unlock`: Собраны нативные Arch-пакеты `gpu-unlock-dkms` и `gpu-unlock-firmware` v1.1.0 в `~/projects/gpu-unlock/packaging/arch/` на базе NVIDIA 610.43.03. Разблокировка FP16/BF16 Tensor Cores для RTX 30xx (GA102-GA106) и RTX 4090.
- `antigravity-rs`: Менеджер аккаунтов Antigravity (`~/projects/antigravity-rs`). Симлинк в `~/.local/bin/antigravity-rs`. Парсинг лимитов CloudCode: при `disabled == true` квота 5h выставляется в 0% (защита от бага ложных 100% при исчерпании weekly); для моделей при отсутствии `remainingFraction` в `quotaInfo` квота = 0%. Вкладка «Подмешивание»: мгновенное физическое удаление сообщений через `delete_conversation_message` из SQLite `steps` и `transcript*.jsonl` с PRAGMA busy_timeout и wal_checkpoint.
- `driftwm`: Wayland композитор с бесконечным холстом. Репозиторий: `~/projects/driftwm`.
- `patch_agy_eligibility`: Скрипт автопатчера `~/projects/patch_agy_eligibility.py` для `agy` (Antigravity CLI). Динамически находит через `gopclntab` и нейтрализует точки проверки eligibility региона РФ (`EligibilityError`, `GetIneligibleTiers`, `GetIneligible`, `IneligibilityFromResult`). Отправлен контакту ларпер линух (@borichdev).
- `agydroid`: Нативный Android-клиент для Antigravity (`~/projects/agydroid`). Чистый Kotlin без Rust/glibc/Termux (Google Cloud Code SSE API `v1internal:streamGenerateContent?alt=sse`). Поддержка Rewind/Undo с диалогом подтверждения и усечением истории; встроенный локальный loopback HTTP-сервер для Google OAuth (Client ID Desktop 884354919052... с callback на localhost, устранена ошибка 400 redirect_uri_mismatch); компактный Low Verbose режим вызова тулов с русскими глаголами; кнопка микрофона с нативным VTT (Voice-to-Text); пружинная тактильная анимация отправки сообщения; прямой ввод пути файлов (`/sdcard/...`) при прикреплении; трехранговый поиск в Drawer (1: Title, 2: User, 3: Assistant); каталог актуальных моделей (Gemini 3.8 Flash/Pro, Claude 3.5/3.7 Sonnet) с 3 уровнями effort (скрыт для Claude); отображение сгенерированных картинок с зумом и экспортом; скрытие клавиатуры при открытии Drawer, удаление плашки движка и редизайн логотипа в минималистичном стиле `drift-shell-rs`. Сборка установлена и запущена на Pixel 9a (`192.168.0.136:5555`).
