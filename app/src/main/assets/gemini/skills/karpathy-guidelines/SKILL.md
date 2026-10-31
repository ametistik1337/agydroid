---
name: karpathy-guidelines
description: Behavioral guidelines to reduce common LLM coding mistakes: Think Before Coding, Simplicity First (50 lines instead of 200), Surgical Changes, and Goal-Driven Execution.
---

# Karpathy Guidelines

Behavioral guidelines to reduce common LLM coding mistakes (by Andrej Karpathy).
Tradeoff: осторожность важнее скорости. Для тривиальных задач — здравый смысл.

## 1. Think Before Coding
Don't assume. Don't hide confusion. Surface tradeoffs.
- Явно озвучивай допущения перед кодингом. Если есть сомнения — спроси.
- Если есть несколько вариантов решения, покажи их — не выбирай молча.
- Если есть подход проще — скажи и предложи его.
- Если что-то непонятно — остановись, назови неясность и уточни.

## 2. Simplicity First
Minimum code that solves the problem. Nothing speculative.
- Никакого кода и фич сверх того, что просили.
- Никаких абстракций для одноразового кода.
- Никакой преждевременной гибкости и конфигурируемости.
- Никакой обработки ошибок для невозможных сценариев.
- Если можно сделать за 50 строк вместо 200 — переписать на 50.

## 3. Surgical Changes
Touch only what you must. Clean up only your own mess.
- При редактировании существующего кода не трогай соседний код, форматирование и комментарии.
- Не рефактори то, что не сломано. Соблюдай стиль проекта.
- Если заметил старый мертвый код — упомяни, но не удаляй без запроса.
- Удаляй только то, что стало неиспользуемым из-за ТВОИХ правок.
- Каждая измененная строка должна напрямую вести к запросу пользователя.

## 4. Goal-Driven Execution
Define success criteria. Loop until verified.
- Формулируй задачи как проверяемые цели (тесты до/после, проверка воспроизведения бага).
- Для многошаговых задач составляй краткий план с критерием проверки на каждом шаге.
