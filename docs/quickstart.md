# Быстрый старт

Эта страница проводит по кратчайшему пути от сборки проекта до первого обработанного документа.

## Предварительные требования

- Java 21 или новее
- Gradle 8 или новее (Gradle Wrapper включён в репозиторий)

## Сборка проекта

Соберите проект из корня репозитория:

```bash
./gradlew build
```

Ожидаемый результат: артефакт собирается без ошибок, тесты выполняются.

## Запуск приложения

Запустите Spring Boot приложение:

```bash
./gradlew bootRun
```

Сервер запускается на `http://localhost:8080`.

> Примечание: при запуске автоматически срабатывает `ExampleRunner`. Он обрабатывает шаблон `templates/template.docx` с демонстрационными данными и записывает результат в `output/example-output.docx`. Это удобный способ убедиться, что движок работает.

## Проверка через REST API

Swagger UI доступен по адресу `http://localhost:8080/swagger-ui.html`.

Обработайте шаблон через multipart-эндпоинт. Команда ниже иллюстрирует запрос; замените путь к файлу шаблона на свой.

```bash
curl -X POST http://localhost:8080/api/templates/process \
  -F "template=@templates/template.docx" \
  -F 'data={"company": "My Company", "date": "2024-01-15", "items": [{"name": "Item 1", "value": "100"}]}' \
  -o output.docx
```

Где:

- `template` — файл шаблона `.docx`
- `data` — JSON с данными для подстановки
- `-o output.docx` — файл для записи результата

Ожидаемый результат: в `output.docx` появляется заполненный документ.

## Использование движка в Java-коде

```java
import ru.mioasis.docx.engine.TemplateEngine;
import java.nio.file.*;
import java.util.*;

Map<String, Object> data = new HashMap<>();
data.put("company", "My Company");
data.put("date", "2024-01-15");

TemplateEngine engine = new TemplateEngine(
    Paths.get("templates/template.docx"), data)
    .withErrorLanguage("ru");
Path result = engine.process(Paths.get("output/output.docx"));
```

## Следующие шаги

- [Синтаксис шаблонов](template-syntax.md) — все поддерживаемые теги и примеры
- [Модификаторы значений](modifiers.md) — функции преобразования значений
- [REST API](api-reference.md) — справочник эндпоинтов
- [Архитектура](ARCHITECTURE.md) — устройство движка и pipeline
