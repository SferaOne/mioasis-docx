# Конфигурация

Параметры приложения задаются в `src/main/resources/application.properties`.

## Свойства приложения

| Свойство | По умолчанию | Описание |
|----------|--------------|----------|
| `spring.application.name` | `mioasis-docx` | Имя приложения |
| `server.port` | `8080` | Порт HTTP-сервера |
| `mioasis.templates.dir` | `./templates` | Директория шаблонов |
| `mioasis.output.dir` | `./output` | Директория результатов |
| `mioasis.errors.language` | `ru` | Язык сообщений об ошибках в документе (`en` или `ru`) |
| `logging.level.ru.mioasis` | `DEBUG` | Уровень логирования пакета приложения |

Пример:

```properties
server.port=8080
mioasis.output.dir=./output
mioasis.errors.language=ru
```

`mioasis.errors.language` также может быть переопределён в коде через `TemplateEngine.withErrorLanguage(...)`.

## Swagger / OpenAPI

| Свойство | По умолчанию | Описание |
|----------|--------------|----------|
| `springdoc.api-docs.path` | `/api-docs` | Путь к OpenAPI JSON |
| `springdoc.swagger-ui.path` | `/swagger-ui.html` | Путь к Swagger UI |
| `springdoc.swagger-ui.operationsSorter` | `method` | Сортировка операций в UI |
| `springdoc.swagger-ui.tagsSorter` | `alpha` | Сортировка тегов в UI |
| `springdoc.swagger-ui.tryItOutEnabled` | `true` | Включить кнопку Try it out |
| `springdoc.api-docs.enabled` | `true` | Включить генерацию OpenAPI |
| `springdoc.swagger-ui.enabled` | `true` | Включить Swagger UI |

## Системные свойства загрузки изображений

`ImageLoader` настраивается системными свойствами JVM (флаг `-D`):

```bash
./gradlew bootRun -Dmioasis.image.connectTimeoutMs=5000 -Dmioasis.image.readTimeoutMs=15000
```

| Свойство | По умолчанию | Описание |
|----------|--------------|----------|
| `mioasis.image.connectTimeoutMs` | `10000` | Таймаут соединения при загрузке изображений, мс |
| `mioasis.image.readTimeoutMs` | `30000` | Таймаут чтения при загрузке изображений, мс |
| `mioasis.s3.endpoint` | — | Кастомный S3-эндпоинт (MinIO и др.) |
| `mioasis.s3.region` | `us-east-1` | Регион S3 |

## Переменные окружения

| Переменная | Назначение |
|------------|------------|
| `MIOASIS_S3_ENDPOINT` | Кастомный S3-эндпоинт (аналог `mioasis.s3.endpoint`) |
| `AWS_REGION` / `AWS_DEFAULT_REGION` | Регион S3 (приоритетнее системного свойства) |

Для приватных бакетов S3 задайте `MIOASIS_S3_ENDPOINT` или сделайте бакет публичным: загрузка выполняется через публичные HTTPS-эндпоинты AWS.

## Логирование

Формат логов задаётся свойством `logging.pattern.console`. По умолчанию:

```properties
logging.pattern.console=%d{yyyy-MM-dd HH:mm:ss} [%thread] %-5level %logger{36} - %msg%n
```

Для диагностики стратегий полезен уровень `DEBUG` для пакета `ru.mioasis` (задан по умолчанию).
