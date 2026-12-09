# Полная спецификация реверс-инжиниринга подсистемы кастомизаций `agy`

Документ описывает внутреннюю архитектуру подсистемы кастомизаций официального бинарника **Google Antigravity CLI** (`agy`, ELF 64-bit x86-64, Go runtime). Реверс выполнен на основе анализа символов `gopclntab`, декомпиляции x86-64 инструкций пакетов `google3/third_party/jetski/cortex/...` и статических структур в секциях `.rodata`/`.data`.

---

## 1. Обзор архитектуры и базовые абстракции

Внутренняя кодовая база Antigravity в монорепозитории Google носит имя **`jetski`**. Менеджер кастомизаций реализован в пакете `google3/third_party/jetski/cortex/customizations/customizations`.

### Базовая структура кастомизации (`baseCustomization`)
Все типы расширений оборачивают `baseCustomization`:
```go
type baseCustomization struct {
    kindName         string // "rules", "skills", "agents", "plugins", "hooks", "mcp_servers", "workflows"
    fileType         string // тип файла расширения
    dirName          string // имя поддиректории в проекте (напр. "rules", "skills")
    globalDir        string // имя поддиректории в глобальном конфиге ~/.gemini/config/
    pathsFile        string // путь к файлу списка
    jsonConfigFile   string // имя единичного конфига (skills.json, plugin.json, mcp_config.json, hooks.json)
    globalFileType   string // тип глобального файла
    defaultEnabled   bool   // включено ли по умолчанию
    refreshType      int    // режим горячей перезагрузки/инвалидации кэша
}
```

### Реализации типов кастомизаций
1. **`topLevelFileCustomization`**: Корневые файлы проекта (`GEMINI.md`, `AGENTS.md`).
2. **`subdirCustomization`**: Модули в подпапках со специальным маркером (`skills/<name>/SKILL.md`).
3. **`fileCustomization`**: Индивидуальные файлы правил (`.agents/rules/*.md`).
4. **`singleFileCustomization`**: Одиночные конфигурационные файлы (`hooks.json`, `mcp_config.json`, `skills.json`).
5. **`compositeCustomization`**: Составные пакеты расширений (`plugin.json`).

---

## 2. Иерархия источников и дискавери (`DiscoveryCategory`)

Источники разделены на строгие категории приоритетов (enum Protobuf `DiscoveryCategory`):

```protobuf
enum DiscoveryCategory {
  DISCOVERY_CATEGORY_UNSPECIFIED = 0;
  DISCOVERY_CATEGORY_WORKSPACE   = 1; // Локальный проект (наивысший приоритет)
  DISCOVERY_CATEGORY_CONFIG      = 2; // Глобальный конфиг пользователя (~/.gemini/config/)
  DISCOVERY_CATEGORY_INSTALLED   = 3; // Установленные плагины
  DISCOVERY_CATEGORY_BUILTIN     = 4; // Встроенные в бинарник/дистрибутив
  DISCOVERY_CATEGORY_GOOGLE3     = 5; // Внутренние Google-источники
}
```

### Алгоритм поиска в файловой системе

```mermaid
flowchart TD
    CWD["Текущая рабочая директория (CWD)"] --> VisitDirs["visitParentDirs (обход вверх по дереву)"]
    VisitDirs --> GitRoot["Git Repo Root (getVcsAndRepoRootCached)"]
    
    subgraph ProjectScanning ["Сканирование каждого уровня"]
        RootFiles["Top-Level: GEMINI.md, AGENTS.md"]
        AgentDir{".agents/ или .agent/ или _agents/ или _agent/?"}
        RulesDir["rules/*.md"]
        SkillsDir["skills/*/SKILL.md"]
        Configs["mcp_config.json, hooks.json"]
    end
    
    VisitDirs --> RootFiles
    VisitDirs --> AgentDir
    AgentDir --> RulesDir
    AgentDir --> SkillsDir
    AgentDir --> Configs
    
    subgraph GlobalScanning ["Глобальный уровень (~/.gemini/)"]
        GlobalConfig["~/.gemini/config/"]
        GlobalRules["~/.gemini/config/rules/*.md"]
        GlobalSkills["~/.gemini/config/skills/*/SKILL.md"]
        GlobalPlugins["~/.gemini/config/plugins/*/"]
        GlobalMCP["~/.gemini/config/mcp_config.json"]
        Builtin["~/.gemini/antigravity/builtin/"]
    end
    
    GitRoot --> GlobalConfig
    GlobalConfig --> GlobalRules
    GlobalConfig --> GlobalSkills
    GlobalConfig --> GlobalPlugins
    GlobalConfig --> GlobalMCP
    GlobalConfig --> Builtin
```

### Порядок обхода директорий проекта (`visitParentDirs`)
1. Начинается с текущей рабочей директории (CWD).
2. Проверяет наличие Git-корня через `getVcsAndRepoRootCached`.
3. Поднимается по родительским директориям до корня Git. Если корня нет — останавливается на корне файловой системы или домашней папке.
4. На каждом уровне ищет:
   - Корневые файлы: `GEMINI.md`, затем `AGENTS.md`.
   - Служебные папки (первая найденная): `.agents/` (каноническая), `.agent/`, `_agents/`, `_agent/`.
   - Внутри папки: `rules/*.md`, `skills/<skill_name>/SKILL.md`, `mcp_config.json`, `hooks.json`.

---

## 3. Подсистема правил (`Rules`)

### Парсинг и Frontmatter
Функция `Manager.parseRuleInfo` (`0x8104480`):
1. Читает файл через `readFileCached` и валидирует UTF-8.
2. Делит содержимое функцией `SplitMarkdownFrontmatter` по границам `---`.
3. **Если Frontmatter отсутствует:** (типично для простого `GEMINI.md` или `AGENTS.md`), правило автоматически помечается как `always_on` (`CORTEX_MEMORY_TRIGGER_ALWAYS_ON`).
4. **Если Frontmatter присутствует:** парсится структура:
   ```yaml
   ---
   trigger: always_on | glob | model_decision | manual
   glob: "**/*.rs"             # Одиночный паттерн
   globs: ["*.ts", "*.js"]     # Массив паттернов
   description: Краткое описание назначения правила
   ---
   ```

### Перечисление триггеров (`CortexMemoryTrigger`)
```protobuf
enum CortexMemoryTrigger {
  CORTEX_MEMORY_TRIGGER_UNSPECIFIED    = 0;
  CORTEX_MEMORY_TRIGGER_ALWAYS_ON      = 1; // Безусловная инжекция в системный промпт
  CORTEX_MEMORY_TRIGGER_GLOB           = 2; // Активация при открытии/редактировании совпавших файлов
  CORTEX_MEMORY_TRIGGER_MODEL_DECISION = 3; // Модель сама решает подгрузить полный текст по описанию
  CORTEX_MEMORY_TRIGGER_MANUAL         = 4; // Ручная активация пользователем
}
```

### Дедупликация и приоритеты (`computeRulePriority`)
1. Дедупликация производится по **абсолютному каноническому пути файла** (`canonical resolved path`). Один и тот же файл никогда не читается и не инжектируется дважды.
2. Приоритет сортировки:
   - Локальные правила CWD > Родительские каталоги > Установленные плагины > Глобальные `~/.gemini/config/rules/` > Встроенные.

---

## 4. Подсистема скиллов (`Skills`)

### Структура каталога скилла
Скилл представляет собой папку:
```
skills/<skill-name>/
├── SKILL.md         # Обязательный файл с описанием и инструкциями
├── scripts/         # Опциональные вспомогательные скрипты
├── examples/        # Опциональные примеры использования
├── resources/       # Шаблоны и активы
└── references/      # Дополнительная документация
```

### Frontmatter спецификация `SKILL.md`
```yaml
---
name: my-tool-skill
description: Исчерпывающее описание того, когда и зачем агент должен использовать этот скилл.
disable-model-invocation: false # Если true, модель не может вызвать скилл самостоятельно
disable-slash-command: false    # Если true, скрывается из автокомплита слеш-команд
---
Инструкции для агента...
```

### Защита парсера: `NormalizeFrontmatterDescription`
Реверс пакета `google3/third_party/jetski/cortex/utils/workflowparse` выявил критическую регулярку нормализации:
```regex
(?m)^([ \t]*description[ \t]*:[ \t]*)([^"'>|\-[{\s\n][^\n\r]*(?::[ \t][^\n\r]*|:))\r?$
```
**Назначение:** автоматически оборачивать в кавычки неэкранированные значения `description:` с двоеточиями, предотвращая сбои YAML-парсера.

---

## 5. Сборка системного промпта (`Prompt Construction`)

Сборка промпта выполняется в пакете `google3/third_party/jetski/cortex/mixins/mixins`.

### 1. Секция правил (`<user_rules>`)
Методы:
- `(*UserRulesSection).Content` (`0x8969560`)
- `(*UserRulesSection).formatMemoriesAsPrompt` (`0x8969ca0`)

Точный формат инжекции каждого правила:
```markdown
<user_rules>
The following are user-defined rules that you MUST ALWAYS FOLLOW WITHOUT ANY EXCEPTION. These rules take precedence over any other instructions.
Review them carefully and always take them into account when you generate responses and code:
<RULE[%[1]s]>
%[2]s
</RULE[%[1]s]>
</user_rules>
```
- `%[1]s` — идентификатор/путь правила (`user_global`, `/path/to/rule.md`).
- `%[2]s` — нормализованное тело правила.

### 2. Секция скиллов (`<skills>`)
Методы: `(*SkillsSection).Content` (`0x896b4e0`), использует шаблон Go `text/template`:
```gotemplate
You can use specialized 'skills' to help you with complex tasks. Each skill has a name and a description listed below.

Skills are folders of instructions, scripts, and resources that extend your capabilities for specialized tasks. Each skill folder contains:
- **SKILL.md** (required): The main instruction file with YAML frontmatter (name, description) and detailed markdown instructions

More complex skills may include additional directories and files as needed, for example:
- **scripts/** - Helper scripts and utilities that extend your capabilities
- **examples/** - Reference implementations and usage patterns
- **resources/** - Additional files, templates, or assets the skill may reference
- **references/** - Contains additional documentation that agents can read when needed

{{if .Data}}
{{- if .Data.PreloadedSkills}}
Certain skills have been preloaded due to their importance to the current task. The content of their SKILL.md has been injected verbatim below, so you DO NOT need to view them:

{{range .Data.PreloadedSkills -}}
<preloaded_skill name="{{.GetName}}" path="{{.GetPath}}" description="{{.GetDescription}}">
{{.GetContent}}
</preloaded_skill>
{{end -}}
{{end}}
{{- if .Data.Skills}}
If a skill seems relevant to your current task, you MUST read its `SKILL.md` instructions before proceeding. You may skip this step only if you are delegating the skill-related task to a subagent that will read and follow the instructions itself.

When viewing these skill files, always use the exact path provided in the "Available skills" list below.

Available skills:
{{range .Data.Skills -}}
- {{.GetName}} ({{.GetPath}}): {{.GetDescription}}
{{end -}}
{{- end}}
{{- if .Data.TruncatedPrompt}}
{{.Data.TruncatedPrompt}}
{{- end}}
{{- end}}
```

### 3. Токен-бюджет и деградация (`Truncation & Demotion`)
Функция: `FormatCustomizationTruncationPrompt` (`0x810bce0`):
- Если правила превышают бюджет контекста, они деградируют (`demoted`) из полного текста в указатели пути (`conditional rules`):
  ```
  The following user-defined rules exceeded the rules token budget and were excluded from inline injection. View the file for further instructions when needed:
  - [absolute_path]: [description]
  ```
- Правила из встроенных плагинов (`builtin plugins`) освобождены от лимита токенов и **всегда инлайнятся полностью**.
- Если скиллы не помещаются в бюджет, в конце выводится:
  ```
  The following items were excluded due to context budget limits: %s
  ```

---

## 6. Конфигурация MCP (`mcp_config.json`)

Парсер ищет `mcp_config.json` в `.agents/mcp_config.json` (проект) и `~/.gemini/config/mcp_config.json` (глобальный).
Формат:
```json
{
  "mcpServers": {
    "server-id": {
      "command": "/path/to/binary",
      "args": ["arg1", "arg2"],
      "env": {
        "ENV_VAR": "value"
      }
    }
  }
}
```

---

## 7. Готовая схема для реализации в `agydroid` (Kotlin)

Для внедрения в Android-клиент `agydroid` на следующем шаге рекомендуются следующие структуры:

```kotlin
// Data Models
enum class DiscoveryCategory { WORKSPACE, CONFIG, INSTALLED, BUILTIN }
enum class RuleTrigger { ALWAYS_ON, GLOB, MODEL_DECISION, MANUAL }

data class RuleCustomization(
    val id: String,
    val path: String,
    val name: String,
    val trigger: RuleTrigger,
    val globs: List<String>,
    val description: String,
    val content: String,
    val category: DiscoveryCategory
)

data class SkillCustomization(
    val name: String,
    val path: String,
    val description: String,
    val content: String,
    val disableModelInvocation: Boolean = false,
    val disableSlashCommand: Boolean = false,
    val isPreloaded: Boolean = false
)

// Repository Interface
interface CustomizationManager {
    suspend fun discoverRules(cwd: File, gitRoot: File?): List<RuleCustomization>
    suspend fun discoverSkills(cwd: File): List<SkillCustomization>
    suspend fun buildUserRulesSection(rules: List<RuleCustomization>, tokenBudget: Int): String
    suspend fun buildSkillsSection(skills: List<SkillCustomization>, tokenBudget: Int): String
}
```
