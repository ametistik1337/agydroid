# agydroid

**agydroid** — автономный агентский интерфейс и среда выполнения Antigravity CLI для Android с расширенными правами Root (KernelSU / Magisk).

---

## 1. Текущий статус и архитектурные решения

### Целевое устройство (проверено через `hoax`):
* **Device:** Google Pixel 10a (`stallion`)
* **OS:** Android 17 (Linux 6.1.157-android14-11, aarch64)
* **Root Provider:** KernelSU Next (`ksunext`, `u:r:ksu:s0`, root uid=0)
* **Storage:** 189GB доступно
* **Текущий статус бинарника:** `antigravity-arm64` (v1.4.8) успешно залит в `/data/local/tmp/antigravity` и протестирован под root через glibc runner (`1.4.8` OK).

---

## 2. Варианты интеграции бинарника и протокола

1. **Режим встроенного демона (Embedded Daemon / IPC):**
   * Приложение запускает `antigravity-arm64` в фоновом Foreground Service с root-правами (`su`).
   * Обмен данными: Bidirectional streaming NDJSON через stdin/stdout (`--input-format stream-json --output-format stream-json --dangerously-skip-permissions`).
   * Плюсы: 100% поддержка всех возможностей Antigravity (инструменты, сабагенты, скиллы, генерация кода, потоковый вывод, ретраи, авторефреш OAuth токенов).
   * Инструменты агента получают прямой доступ к shell root телефона.

2. **Режим прямого API-клиента (Reverse-Engineered Google Backend):**
   * Прямое обращение к `https://daily-cloudcode-pa.googleapis.com/v1internal:streamGenerateContent?alt=sse` по Protobuf / SSE.
   * OAuth2 токены из `oauth_creds.json`.
   * Плюсы: Минимальный вес APK (не требуется тащить 200MB бинарник).
   * Минусы: Необходимость полностью реализовать агентский цикл (tool use execution loop, permissions, context manager).

3. **Рекомендуемый гибридный подход:**
   * Основной стек: **Kotlin + Jetpack Compose** (Material You / Dynamic Theme).
   * Фоновый сервис держит процесс `agy` под Root, стримит события в UI через Kotlin Flow / Coroutines.
   * Root-права позволяют агенту выполнять любые системные команды, автоматизировать действия через ADB/input, анализировать логи и файлы системы.

---

## 3. Структура проекта

```
agydroid/
├── bin/
│   └── antigravity-arm64      # Официальный ELF binary v1.4.8 (Google aarch64)
├── app/                       # Android App (Kotlin + Compose)
├── tools/                     # Скрипты деплоя, тестов и реверса
└── docs/                      # Протокол, схемы запросов, заметки
```
