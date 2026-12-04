# Архитектура проекта mioasis-docx

## Обзор

**mioasis-docx** — REST API сервис на Spring Boot для обработки шаблонов документов формата DOCX (Microsoft Word). Система использует Jinja2-подобный синтаксис разметки шаблонов и построена на **Pipeline архитектуре** с применением **паттерна Strategy** для обработки различных типов тегов.

> **Примечание:** поддержка XLSX (Microsoft Excel) удалена; в настоящее время обрабатывается только формат DOCX. Классы `XlsxDocument`/`XlsxProcessor` и соответствующие ветки логики исключены из кодовой базы.

Версия: **0.0.1**  
Java: **21**  
Сборка: **Gradle 8+**  
Библиотеки: Spring Boot 3.5.0, Apache POI 5.4.0, Jinjava 2.8.1, CommonMark 0.22.0, Jsoup 1.18.1

---

## 1. Структура проекта

```
mioasis-docx/
├── build.gradle                          # Сборка и зависимости
├── settings.gradle                       # Настройки Gradle
├── gradlew / gradle/                     # Gradle Wrapper
├── README.md                             # Документация проекта
├── docs/                                 # Документация
│   ├── ARCHITECTURE.md                   # Настоящий файл
│   ├── README.md                         # Указатель документации
│   ├── quickstart.md                     # Быстрый старт
│   ├── template-syntax.md                # Синтаксис шаблонов
│   ├── modifiers.md                      # Справочник модификаторов
│   ├── api-reference.md                  # REST API
│   ├── configuration.md                  # Конфигурация
│   ├── development.md                    # Разработка
│   └── troubleshooting.md                # Устранение неполадок
├── templates/                            # Директория шаблонов
│   ├── template.docx                     # Основной шаблон
│   ├── note.docx                         # Включаемый файл
│   ├── invoice.docx                      # Шаблон счёта
│   ├── part_2.docx                       # Файл с именованными блоками
│   └── pictures/                         # Изображения для шаблонов
├── output/                               # Директория результатов
│   ├── output.docx
│   └── example-output.docx
├── src/
│   ├── main/
│   │   ├── java/ru/mioasis/docx/
│   │   │   ├── MioasisDocxApplication.java       # Точка входа Spring Boot
│   │   │   ├── ExampleRunner.java             # Пример использования (CLI)
│   │   │   ├── api/                           # REST API слой
│   │   │   │   ├── TemplateController.java    # REST контроллер
│   │   │   │   └── dto/                       # DTO объекты
│   │   │   │       ├── ProcessTemplateRequest.java
│   │   │   │       └── ProcessTemplateResponse.java
│   │   │   ├── config/                        # Конфигурация
│   │   │   │   └── OpenApiConfig.java         # Swagger/OpenAPI
│   │   │   ├── document/                      # Абстракция документов
│   │   │   │   ├── Document.java              # Интерфейс документа
│   │   │   │   └── docx/
│   │   │   │       ├── DocxDocument.java      # Обёртка над DOCX
│   │   │   │       └── DocxProcessor.java     # Процессор DOCX (устаревший)
│   │   │   ├── engine/                        # Движок обработки
│   │   │   │   ├── TemplateEngine.java        # Главный движок
│   │   │   │   ├── pipeline/                  # Pipeline инфраструктура
│   │   │   │   │   ├── TagStrategy.java       # Интерфейс стратегии
│   │   │   │   │   ├── PipelineContext.java   # Контекст выполнения
│   │   │   │   │   ├── EngineError.java       # Модель ошибки
│   │   │   │   │   ├── ErrorRenderer.java     # Рендеринг ошибок в документ
│   │   │   │   │   └── ErrorMessages.java     # Локализация сообщений
│   │   │   │   ├── tag/                       # Стратегии тегов
│   │   │   │   │   ├── jinjava/               # Jinjava-рендеринг
│   │   │   │   │   │   ├── JinjavaStrategy.java           # Основная стратегия
│   │   │   │   │   │   ├── ConditionStatementStrategy.java # Условные операторы (отключена)
│   │   │   │   │   │   └── ChoiceStatementStrategy.java   # Switch/case (отключена)
│   │   │   │   │   ├── includes/              # Include/Import
│   │   │   │   │   │   ├── IncludeStrategy.java
│   │   │   │   │   │   └── IncludeProcessor.java
│   │   │   │   │   ├── markdown/              # Markdown
│   │   │   │   │   │   └── MarkdownStrategy.java
│   │   │   │   │   ├── html/                  # HTML
│   │   │   │   │   │   └── HtmlStrategy.java
│   │   │   │   │   ├── image/                 # Изображения
│   │   │   │   │   │   ├── ImageStrategy.java
│   │   │   │   │   │   ├── ImageFilter.java   # Jinjava-фильтр | image
│   │   │   │   │   │   └── ImageLoader.java   # Загрузка (http/s3/ftp/file/data)
│   │   │   │   │   ├── modifier/              # Модификаторы значений
│   │   │   │   │   │   ├── Modifier.java                 # Интерфейс
│   │   │   │   │   │   ├── AbstractModifier.java         # Базовый класс
│   │   │   │   │   │   ├── ModifierRegistry.java         # Реестр модификаторов
│   │   │   │   │   │   ├── FnBlockPreprocessorStrategy.java # Препроцессор {%fn %}
│   │   │   │   │   │   ├── ModifierStrategy.java         # Стратегия модификаторов
│   │   │   │   │   │   ├── EmptyModifier.java            # {%fn empty(value) %}
│   │   │   │   │   │   ├── HideModifier.java             # {%fn hide(value) %}
│   │   │   │   │   │   ├── CoalesceModifier.java         # {%fn coalesce(value, default) %}
│   │   │   │   │   │   ├── DateModifier.java             # {%fn date(pattern, value) %}
│   │   │   │   │   │   ├── FormatModifier.java           # {%fn format(pattern, value) %}
│   │   │   │   │   │   ├── RoundModifier.java            # {%fn round(value, precision) %}
│   │   │   │   │   │   ├── JoinModifier.java             # {%fn join(items, separator) %}
│   │   │   │   │   │   ├── CapitalizeModifier.java       # {%fn capitalize(value) %}
│   │   │   │   │   │   ├── UpperModifier.java            # {%fn upper(value) %}
│   │   │   │   │   │   └── LowerModifier.java            # {%fn lower(value) %}
│   │   │   │   │   ├── placeholder/          # Placeholder (отключена)
│   │   │   │   │   │   └── PlaceholderStrategy.java
│   │   │   │   │   └── loops/                # Loops (отключена)
│   │   │   │   │       └── LoopStrategy.java
│   │   │   │   └── utils/                    # Утилиты
│   │   │   │       ├── HtmlToXwpf.java       # Конвертер HTML → XWPF
│   │   │   │       └── CellCopier.java       # Копирование ячеек таблиц
│   │   │   └── resources/
│   │   │       └── application.properties    # Конфигурация приложения
│   └── test/java/ru/mioasis/docx/
│       ├── TagStrategyTests.java                    # Unit тесты стратегий
│       └── engine/tag/jinjava/
│           └── ChoiceStatementStrategyTest.java     # Тесты switch/case
```

---

## 2. Модули проекта

### 2.1. Модуль `api` — REST API слой

**Классы:** `TemplateController`, `ProcessTemplateRequest`, `ProcessTemplateResponse`

Обеспечивает HTTP API для обработки шаблонов документов.

**Эндпоинты:**

| Метод | Путь | Описание |
|-------|------|----------|
| `POST` | `/api/templates/process` | Multipart-загрузка шаблона + JSON данных → возвращает файл |
| `POST` | `/api/templates/process-json` | JSON с путём к шаблону → возвращает статус |
| `GET` | `/api/templates/formats` | Список поддерживаемых форматов и тегов |

**Поддерживаемые форматы:** `.docx`

### 2.2. Модуль `config` — Конфигурация

**Класс:** `OpenApiConfig`

Настраивает Swagger/OpenAPI документацию для API.

### 2.3. Модуль `document` — Абстракция документов

**Интерфейс:** `Document` — базовый контракт (`save()`, `getInputStream()`, `getFormat()`)

**Подмодули:**

- **`document/docx/`**
  - `DocxDocument` — обёртка над `XWPFDocument` (Apache POI). Предоставляет доступ к параграфам, таблицам, методам `extractAllText()`, `save()`, `reloadFromBytes()`.
  - `DocxProcessor` — устаревший процессор, заменён на JinjavaStrategy.

### 2.4. Модуль `engine` — Движок обработки шаблонов

Ядро системы. Состоит из трёх подмодулей.

#### 2.4.1. `engine/` — Точка входа

**`TemplateEngine`** — главный класс движка.

**Процесс работы:**
1. **Определение формата** — по расширению файла (только `.docx`; прочие расширения → `IllegalArgumentException`)
2. **Анализ шаблона** — извлечение текста из XML документа, сканирование на наличие тегов
3. **Определение стратегий** — по обнаруженным тегам формируется список стратегий
4. **Создание документа** — инициализация `DocxDocument`
5. **Выполнение Pipeline** — стратегии выполняются в порядке приоритета
6. **Рендеринг ошибок** — ошибки выводятся в документ (комментарии DOCX)
7. **Сохранение результата**

#### 2.4.2. `engine/pipeline/` — Pipeline инфраструктура

- **`TagStrategy`** — интерфейс стратегии с методом `process(PipelineContext)` и дефолтным `getPriority()`
- **`PipelineContext`** — контекст выполнения, содержащий:
  - `data` — данные для подстановки
  - `strategies` — список стратегий (сортируется по приоритету)
  - `document` — обрабатываемый документ
  - `scratch` — временное хранилище для обмена данными между стратегиями
  - `extractedBlocks` — блоки, извлечённые из include/import
  - `templatePaths` — пути к внешним файлам (для include/import)
  - `baseDir` — базовая директория для поиска внешних файлов
  - `format` — формат документа (`DOCX`)
  - `errors` — список ошибок
  - `errorLanguage` — язык сообщений (`en` или `ru`)
- **`EngineError`** — модель ошибки с типом, сообщением, источником, stack trace, индексом параграфа
- **`ErrorRenderer`** — рендерит ошибки в документ:
  - DOCX: комментарии Word, привязанные к параграфам (через ZIP-манипуляции с XML)
- **`ErrorMessages`** — локализация сообщений (английский/русский)

#### 2.4.3. `engine/tag/` — Стратегии обработки тегов

Каждая стратегия реализует интерфейс `TagStrategy` и имеет свой приоритет.

**Порядок выполнения стратегий:**

| Приоритет | Стратегия | Описание |
|-----------|-----------|----------|
| 2 | `IncludeStrategy` | Обработка `{% include %}` и `{% from ... import %}` |
| 3 | `MarkdownStrategy` | Обработка `{{md variable}}` |
| 3 | `HtmlStrategy` | Обработка `{{html variable}}` |
| 5 | `ImageStrategy` | Обработка `{{ var \| image }}` |
| 11 | `FnBlockPreprocessorStrategy` | Преобразование `{%fn ... %}` → `$___...` |
| 12 | `JinjavaStrategy` | Jinjava-рендеринг (`{{ }}`, `{% %}`, `{% if %}`, `{% for %}`) |
| 13 | `ModifierStrategy` | Обработка `$___modifier(args)` |

**Пользовательские стратегии** добавляются через `TemplateEngine.withStrategy()` и выполняются после всех стандартных стратегий.

**Отключённые стратегии** (заменены на JinjavaStrategy):
- `PlaceholderStrategy` (приоритет 5) — заменял `{{ variable }}` через regex
- `LoopStrategy` (приоритет 4) — обрабатывал `{%tr for %}`, `{%tc for %}`
- `ConditionStatementStrategy` (приоритет 10) — `{% if %}`, `{% elif %}`, `{% else %}`, `{% endif %}`
- `ChoiceStatementStrategy` (приоритет 9) — `{% switch %}`, `{% case %}`, `{% default %}`, `{% endswitch %}`

#### 2.4.4. `engine/tag/jinjava/` — Jinjava-рендеринг

**`JinjavaStrategy`** — ключевая стратегия, выполняющаяся на уровне сырого XML внутри ZIP-архива DOCX.

**Процесс:**
1. Сериализация документа в байты (ZIP)
2. Распаковка XML-файлов
3. **Нормализация** — объединение разбитых Word'ом `<w:t>` элементов в параграфах
4. **Извлечение блочных тегов** — `{% for %}`, `{% endfor %}` извлекаются из XML-структуры параграфов на уровень документа, чтобы Jinjava мог повторять XML-параграфы
5. **Обработка строк таблиц** — для циклов, охватывающих строки таблиц, теги извлекаются из ячеек и размещаются снаружи `<w:tr>`
6. **Экранирование `$`** — Jinjava интерпретирует `$___...` как переменную, поэтому `$` временно заменяется
7. **Рендеринг** — Jinjava обрабатывает `{{ var }}`, `{% for %}`, `{% if %}`, `{% endif %}`, `{% endfor %}`
8. **Восстановление `$`**
9. **Упаковка обратно в ZIP** и перезагрузка документа

**Обрабатываемые XML-файлы:**
- DOCX: `word/document.xml`, `word/header*.xml`, `word/footer*.xml`

#### 2.4.5. `engine/tag/includes/` — Include/Import

**`IncludeStrategy`** — обрабатывает `{% include file %}` и `{% from file import block %}`.

**`IncludeProcessor`** — загружает внешние файлы:
- `.md` — читает как текст, конвертирует Markdown → HTML (через CommonMark)
- `.docx` — извлекает XML из ZIP, конвертирует в HTML с сохранением форматирования (жирный, курсив, размер, цвет)

**Блоки** размечаются как `{% set block_name %} ... {% endset %}`.

#### 2.4.6. `engine/tag/markdown/` — Markdown

**`MarkdownStrategy`** — обрабатывает `{{md variable }}`.

Конвертирует Markdown → HTML (с поддержкой GFM-таблиц, зачёркивания, автолинков через CommonMark), затем вставляет HTML в DOCX с сохранением форматирования через `HtmlToXwpf`.

#### 2.4.7. `engine/tag/html/` — HTML

**`HtmlStrategy`** — обрабатывает `{{html variable }}`.

Вставляет сырой HTML-контент из переменной. Для DOCX использует `HtmlToXwpf` для конвертации HTML в форматированный текст.

#### 2.4.8. `engine/tag/image/` — Изображения

**`ImageStrategy`** — обрабатывает `{{ var | image }}`.

Работает в два прохода на уровне XML:
1. Замена `{{ var | image }}` → `pic_{uuid}` в текстовых узлах + переименование заглушек DOCX (`pic:cNvPr/@name`)
2. Подстановка реальных изображений — загрузка через `ImageLoader`, добавление в ZIP, обновление relationships

**`ImageFilter`** — Jinjava-фильтр `| image`, загружает изображение и возвращает ключ `pic_...` для `ImageStrategy`. Значение переменной может быть строкой-источником или объектом `{"url":"..."}` / `{"src":"..."}` / `{"path":"..."}`.

**`ImageLoader`** — загрузка байтов изображения из произвольного source-строки. Поддерживаемые источники:
- `http(s)://...` — HTTP GET (в т.ч. QR-генераторы)
- `data:image/...;base64,...` — data-URI
- `file:///path` или локальный путь (поиск относительно `baseDir`, `templates/`, `templates/pictures/`)
- `ftp://user:pass@host/path` — FTP
- `s3://bucket/key` — S3 (публичный HTTPS-эндпоинт или `MIOASIS_S3_ENDPOINT` для MinIO/custom)

Таймауты настраиваются системными свойствами `mioasis.image.connectTimeoutMs` (по умолч. 10000) и `mioasis.image.readTimeoutMs` (по умолч. 30000). Расширение определяется по URL и magic bytes (`detectExtension`).

#### 2.4.9. `engine/tag/modifier/` — Модификаторы значений

Система модификаторов для преобразования значений перед вставкой.

**Архитектура:**
- `Modifier` — интерфейс с методами `getName()` и `apply(String arg, Map<String, Object> data)`
- `AbstractModifier` — базовый класс
- `ModifierRegistry` — реестр, регистрирует и ищет модификаторы по имени

**Pipeline модификаторов:**
1. `FnBlockPreprocessorStrategy` (priority 11) — заменяет `{%fn modifier(args) %}` → `$___modifier(args)`
2. `JinjavaStrategy` (priority 12) — рендерит `{{}}` внутри аргументов
3. `ModifierStrategy` (priority 13) — находит `$___modifier(args)` и применяет модификатор

**Доступные модификаторы:**

| Имя | Синтаксис | Описание |
|-----|-----------|----------|
| `empty` | `{%fn empty(value) %}` | Если пусто → "Не указан" |
| `hide` | `{%fn hide(value) %}` | Если пусто → "" |
| `coalesce` | `{%fn coalesce(value, default) %}` | Если пусто → default |
| `date` | `{%fn date("pattern", value) %}` | Форматирование даты |
| `format` | `{%fn format("pattern", value) %}` | Форматирование числа |
| `round` | `{%fn round(value, precision) %}` | Округление числа |
| `join` | `{%fn join(items, ", ") %}` | Объединение списка |
| `capitalize` | `{%fn capitalize(value) %}` | Первая буква заглавная |
| `upper` | `{%fn upper(value) %}` | Верхний регистр |
| `lower` | `{%fn lower(value) %}` | Нижний регистр |

#### 2.4.10. `engine/utils/` — Утилиты

- **`HtmlToXwpf`** — конвертирует HTML в элементы XWPF (DOCX) с сохранением форматирования. Поддерживает: `p`, `br`, `b`, `strong`, `i`, `em`, `u`, `h1-h6`, `ul`, `ol`, `li`, `table`, `tr`, `td`, `th`, `span`, `font`, `a`, `div`, CSS `style` (font-weight, font-style, text-decoration, color, font-size, font-family).
- **`CellCopier`** — создаёт глубокую копию ячейки таблицы DOCX с сохранением всех свойств, стилей и текста.

### 2.5. Модуль тестирования

- **`TagStrategyTests`** — unit тесты для проверки:
  - Получения значений из контекста (простой, вложенный, отсутствующий ключ)
  - Парсинга loop тегов (`{%tr for %}`, `{%tc for %}`, вложенные пути)
- **`ChoiceStatementStrategyTest`** — тесты трансформации switch/case (`{% switch %}`, `{% case %}`, `{% default %}`, `{% endswitch %}`) в `if/elif/else`

## 3. Язык разметки шаблонов

Система использует **Jinja2-подобный синтаксис** (расширенный) для разметки шаблонов DOCX.

### 3.1. Placeholder — подстановка переменных

**Синтаксис:** `{{ variable }}`

Поддерживает навигацию по вложенным объектам: `{{ user.name }}`, `{{ order.total }}`.

Значение вставляется как текст. Обрабатывается библиотекой **Jinjava** (Java-порт Jinja2).

### 3.2. Циклы (Loops)

Jinjava-синтаксис (рекомендуемый):
```
{% for item in items %}
  {{ item.name }} — {{ item.value }}
{% endfor %}
```

Устаревший синтаксис (DOCX, обрабатывается на уровне таблиц):

**Цикл по строкам таблицы:**
```
{%tr for item in items %}
  {{ item.name }}    {{ item.value }}
{%tr endfor %}
```

**Цикл по колонкам таблицы:**
```
{%tc for item in items %}
  {{ item.header }}
{%tc endfor %}
```

**Внутреннее устройство:**
- JinjavaStrategy работает на уровне XML: находит параграфы/строки таблиц между `{% for %}` и `{% endfor %}`, извлекает их из XML-структуры на уровень документа, чтобы Jinjava мог повторять XML-элементы.
- Для строк таблиц DOCX: если в строке есть `{% for %}` и `{% endfor %}` в разных ячейках, теги извлекаются наружу, а строка остаётся для повторения Jinjava.

### 3.3. Условные операторы (Conditionals)

**Синтаксис:**
```
{% if condition %}
  {{ value }}
{% elif other_condition %}
  {{ other_value }}
{% else %}
  {{ default_value }}
{% endif %}
```

Поддерживаются стандартные операторы сравнения: `==`, `!=`, `<`, `>`, `<=`, `>=`.

В отключённой `ConditionStatementStrategy` также были реализованы кастомные фильтры: `eq`, `ne`, `gt`, `lt`, `ge`, `le`, `and`, `or`.

### 3.4. Switch/Case (Choice)

**Синтаксис:**
```
{% switch(value) %}
  {% case 25 %}
    {{ value_1 }}
  {% case "success" %}
    {{ value_2 }}
  {% default %}
    {{ value_3 }}
{% endswitch %}
```

Трансформируется в `{% if %}...{% elif %}...{% else %}...{% endif %}`.  
Стратегия **отключена** (закомментирована).

### 3.5. Include — включение внешних файлов

**Синтаксис:**
```
{% include note.docx %}
{% include header.md %}
```

Поддерживаемые форматы:
- `.docx` — содержимое конвертируется в HTML с сохранением форматирования
- `.md` — Markdown конвертируется в HTML

### 3.6. Import — импорт именованных блоков

**Синтаксис:**
```
{% from part_2.docx import block_2 %}
```

Разметка блока в файле-источнике:
```
{% set block_2 %}
Это содержимое блока
{% endset %}
```

### 3.7. Markdown — вставка Markdown-текста

**Синтаксис:** `{{md variable }}`

Значение переменной интерпретируется как Markdown (с расширениями GFM):
- Таблицы
- Зачёркивание
- Автоссылки

Для DOCX: Markdown → HTML → форматированный текст (через `HtmlToXwpf`)

### 3.8. HTML — вставка HTML-контента

**Синтаксис:** `{{html variable }}`

Значение переменной вставляется как HTML:
- Для DOCX: конвертируется в форматированный текст (Jsoup → HtmlToXwpf)

### 3.9. Изображения

**Синтаксис:** `{{ stamp | image }}`

Значение переменной — путь к файлу или URL изображения.  
Изображение загружается и вставляется в документ.

### 3.10. Модификаторы значений (Fn-блоки)

**Синтаксис:** `{%fn modifierName(args) %}`

Модификаторы преобразуют значения перед вставкой. Аргументы могут содержать `{{ variable }}` для подстановки данных.

**Примеры:**
```
{%fn empty({{userName}}) %}
{%fn date("YYYY MMMM d", {{date}}) %}
{%fn format(",.2f", {{total}}) %}
{%fn join({{userName}}, ", ", {{userSurname}}) %}
{%fn capitalize({{userName}}) %}
{%fn upper({{userName}}) %}
{%fn coalesce({{value}}, "по умолчанию") %}
{%fn round({{value}}, 2) %}
```

**Внутреннее устройство:**
1. `FnBlockPreprocessorStrategy` заменяет `{%fn modifier(args) %}` → `$___modifier(args)`
2. Jinjava рендерит `{{ }}` внутри аргументов
3. `ModifierStrategy` находит `$___modifier(value)` и применяет модификатор

---

## 4. Архитектурные решения

### 4.1. Pipeline + Strategy

Система построена на паттернах **Pipeline** и **Strategy**:
- **Pipeline** — стратегии выполняются последовательно в порядке приоритета
- **Strategy** — каждая стратегия инкапсулирует алгоритм обработки конкретного типа тегов
- Контекст (`PipelineContext`) передаётся между стратегиями, позволяя им обмениваться данными через `scratch`

### 4.2. Обработка на уровне XML

Вместо работы с высокоуровневым API Apache POI, ключевые стратегии (JinjavaStrategy, FnBlockPreprocessorStrategy, ModifierStrategy, ImageStrategy) работают на уровне **сырого XML** внутри ZIP-архивов DOCX:

1. Сериализация документа в байты
2. Распаковка ZIP
3. Модификация XML-файлов
4. Упаковка обратно в ZIP
5. Перезагрузка документа

Это позволяет:
- Обходить ограничения POI при работе с разбитыми тегами
- Использовать Jinjava для рендеринга шаблонов на уровне XML
- Работать с циклами, охватывающими XML-структуры (параграфы, строки таблиц)

### 4.3. Нормализация тегов

Microsoft Word разбивает текст по разным run-элементам (`<w:r>`), что приводит к разбивке шаблонных тегов:
```
<w:r><w:t>{</w:t></w:r><w:r><w:t>{% for item in items %}</w:t></w:r>
```
Система нормализует такие теги, объединяя текст всех `<w:t>` в параграфе в один run, если параграф содержит шаблонные теги.

### 4.4. Обработка ошибок

- Каждая стратегия выполняется в try-catch — при ошибке стратегия пропускается, ошибка добавляется в список
- После выполнения всего pipeline ошибки рендерятся в документ:
  - DOCX: комментарии Word, привязанные к строкам с ошибками
- Локализация сообщений: английский (`en`) и русский (`ru`)

### 4.5. Экранирование `$`

Jinjava интерпретирует `$___modifierName` как переменную. Для предотвращения ошибок:
- JinjavaStrategy временно заменяет `$` на `_JINJAVA_DOLLAR_ESCAPE_X7K9_` перед рендерингом
- После рендеринга заменяет обратно

---

## 5. Зависимости (ключевые)

| Библиотека | Версия | Назначение |
|------------|--------|------------|
| Spring Boot | 3.5.0 | REST API, DI, конфигурация |
| Apache POI | 5.4.0 | Работа с DOCX (XWPF) |
| Jinjava | 2.8.1 | Jinja2-подобный рендеринг шаблонов |
| CommonMark | 0.22.0 | Парсинг Markdown (с GFM-расширениями) |
| Jsoup | 1.18.1 | Парсинг HTML |
| Jackson | (Spring Boot) | JSON (де)сериализация |
| Lombok | (последняя) | Генерация кода (@Data, @Builder, @Slf4j) |
| SpringDoc | 2.5.0 | Swagger/OpenAPI документация |

---

## 6. Конфигурация

Параметры задаются в `src/main/resources/application.properties`:

| Параметр | По умолчанию | Описание |
|----------|--------------|----------|
| `server.port` | `8080` | Порт HTTP-сервера |
| `mioasis.templates.dir` | `./templates` | Директория шаблонов |
| `mioasis.output.dir` | `./output` | Директория результатов |
| `mioasis.errors.language` | `ru` | Язык сообщений об ошибках (`en` / `ru`) |
| `springdoc.api-docs.path` | `/api-docs` | Путь OpenAPI JSON |
| `springdoc.swagger-ui.path` | `/swagger-ui.html` | Путь Swagger UI |
| `logging.level.ru.mioasis` | `DEBUG` | Уровень логирования приложения |

Системные свойства для `ImageLoader` (через `-D`):

| Свойство | По умолчанию | Описание |
|----------|--------------|----------|
| `mioasis.image.connectTimeoutMs` | `10000` | Таймаут соединения при загрузке изображений |
| `mioasis.image.readTimeoutMs` | `30000` | Таймаут чтения при загрузке изображений |
| `mioasis.s3.endpoint` | — | Кастомный S3-эндпоинт (MinIO и др.) |
| `mioasis.s3.region` | `us-east-1` | Регион S3 |

Переменные окружения для S3: `MIOASIS_S3_ENDPOINT`, `AWS_REGION` / `AWS_DEFAULT_REGION`.