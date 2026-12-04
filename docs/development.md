# Разработка

Руководство для разработчиков, работающих с кодом Mioasis.

## Требования и окружение

- Java 21+
- Gradle 8+

## Команды

| Команда | Назначение |
|---------|------------|
| `./gradlew build` | Сборка проекта и выполнение тестов |
| `./gradlew bootRun` | Запуск Spring Boot приложения |
| `./gradlew test` | Запуск только тестов |
| `./gradlew clean` | Очистка артефактов сборки |

## Структура модулей

Проект — однопоточное Spring Boot приложение. Ключевые пакеты в `src/main/java/ru/mioasis/docx/`:

| Пакет | Назначение |
|-------|------------|
| `api` | REST-контроллер и DTO |
| `config` | Конфигурация OpenAPI/Swagger |
| `document` | Абстракция документов (`Document`, `DocxDocument`) |
| `engine` | Движок обработки (`TemplateEngine`) |
| `engine.pipeline` | Инфраструктура pipeline: `TagStrategy`, `PipelineContext`, ошибки и их рендеринг |
| `engine.tag` | Стратегии обработки тегов (включая `jinjava`, `includes`, `markdown`, `html`, `image`, `modifier`) |
| `engine.utils` | Утилиты: `HtmlToXwpf`, `CellCopier` |

## Модель обработки

1. `TemplateEngine.process(outputPath)` определяет формат (`.docx`) и создаёт `DocxDocument`.
2. `determineStrategies` сканирует содержимое шаблона и собирает список стратегий по обнаруженным тегам.
3. Создаётся `PipelineContext` с данными, документом и стратегиями.
4. `PipelineContext.execute()` выполняет стратегии в порядке приоритета.
5. `ErrorRenderer` добавляет накопленные ошибки в документ как комментарии Word.
6. Документ сохраняется по выходному пути.

Стратегии выбираются по обнаруженным тегам:

| Обнаруженный тег | Добавляемые стратегии |
|------------------|-----------------------|
| `{% include %}` или `{% from %}` | `IncludeStrategy` |
| `{{md` | `MarkdownStrategy` |
| `{{html` | `HtmlStrategy` |
| `{{` или `{%` | `JinjavaStrategy` |
| `| image` | `ImageStrategy` |
| `{%fn` | `FnBlockPreprocessorStrategy`, `ModifierStrategy` |

При ошибке анализа добавляется полный набор стратегий по умолчанию.

## Контракт стратегии

Стратегия реализует интерфейс `TagStrategy`:

```java
public interface TagStrategy {
    void process(PipelineContext context);
    default int getPriority() { return Integer.MAX_VALUE; }
}
```

- `process(context)` выполняет обработку своего типа тегов.
- `getPriority()` определяет порядок выполнения: меньшее значение — раньше.
- Стратегия может читать данные через `context.getData()`, документ через `context.getDocument()`, обмениваться состоянием через `context.getScratch(...)` / `context.setScratch(...)`.

## Добавление новой стратегии

1. Создайте класс в `engine/tag/<ваш_тип>/` и реализуйте `TagStrategy`.

```java
public class MyStrategy implements TagStrategy {
    @Override
    public void process(PipelineContext context) {
        // Логика обработки
    }

    @Override
    public int getPriority() {
        return 10; // Порядок выполнения
    }
}
```

2. Зарегистрируйте стратегию в `TemplateEngine.determineStrategies`, добавив ветку по вашему тегу.

3. Опционально добавьте распознавание вашего тега в `extractTags`.

### Добавление пользовательской стратегии без правки движка

`TemplateEngine` позволяет подключить собственную стратегию через builder:

```java
TemplateEngine engine = new TemplateEngine(templatePath, data)
    .withStrategy(new MyStrategy())
    .withErrorLanguage("ru");
```

Пользовательские стратегии выполняются после стандартных в том же pipeline.

## Обработка на уровне XML

Ключевые стратегии (`JinjavaStrategy`, `FnBlockPreprocessorStrategy`, `ModifierStrategy`, `ImageStrategy`) работают не через высокоуровневый API Apache POI, а на уровне сырого XML внутри ZIP-архива DOCX:

1. Документ сериализуется в байты.
2. XML-файлы распаковываются из ZIP.
3. XML модифицируется.
4. Код запаковывает обратно в ZIP.
5. Документ перезагружается из байтов.

Обрабатываются файлы `word/document.xml`, `word/header*.xml`, `word/footer*.xml`. Такой подход позволяет обходить ограничения POI при работе с разбитыми Word'ом тегами и использовать Jinjava для повторения XML-структур в циклах.

## Рендеринг Jinjava

`JinjavaStrategy` выполняет рендеринг в два прохода:

- строгий проход (`failOnUnknownTokens=true`) — собирает ошибки (неопределённые переменные и т.п.);
- обычный проход (`failOnUnknownTokens=false`) — рендерит результат, не прерываясь.

Конфигурация Jinjava: `trimBlocks=true`, `lstripBlocks=true`. Перед рендером символ `$` временно заменяется маркером, чтобы Jinjava не интерпретировал маркеры модификаторов `$___...` как переменные, а после рендера восстанавливается.

## Рендеринг ошибок в документ

`ErrorRenderer` добавляет накопленные ошибки обработки в DOCX как комментарии Word, привязанные к параграфам, где произошла ошибка. Если привязать невозможно — добавляет раздел ошибок в конец документа.

Модель ошибки: `EngineError` с типом, сообщением, источником, stack trace, индексом и текстом параграфа. Язык сообщений локализуется через `ErrorMessages` (`en`/`ru`).

## Тестирование

Проект использует JUnit 5. Тесты находятся в `src/test/java/ru/mioasis/docx/`:

- `TagStrategyTests` — проверка `PlaceholderStrategy.getValue` (простой, вложенный, отсутствующий ключ) и `LoopStrategy.parseLoopTag` (row/column, вложенные пути).
- `engine/tag/jinjava/ChoiceStatementStrategyTest` — проверка трансформации `{% switch %}` в `{% if %}`.

Запуск тестов:

```bash
./gradlew test
```

## Пример обработки шаблона

`ExampleRunner` (реализация `ApplicationRunner`) срабатывает при запуске приложения, обрабатывает `templates/template.docx` с демонстрационными данными и записывает результат в `output/example-output.docx`. Его удобно использовать для ручной проверки во время разработки.

## Публичная Java API движка

```java
TemplateEngine(Path templatePath, Map<String, Object> data)
```

Методы:

- `withStrategy(TagStrategy)` — добавить пользовательскую стратегию.
- `withErrorLanguage(String lang)` — задать язык ошибок (`en`/`ru`).
- `process(Path outputPath)` — обработать шаблон и сохранить результат. Возвращает путь к результату.