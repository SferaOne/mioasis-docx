package ru.mioasis.docx.engine.pipeline;

/**
 * Предоставляет локализованные сообщения для ошибок обработки шаблонов.
 * Поддерживает английский (en) и русский (ru) языки.
 */
public class ErrorMessages {

    private final String language;

    public ErrorMessages(String language) {
        this.language = (language != null && language.equalsIgnoreCase("ru")) ? "ru" : "en";
    }

    public ErrorMessages() {
        this("en");
    }

    public String getLanguage() {
        return language;
    }

    /**
     * Возвращает true, если выбран русский язык.
     */
    public boolean isRussian() {
        return "ru".equals(language);
    }

    // ==================== Типы ошибок ====================

    /**
     * Возвращает локализованное название типа ошибки.
     */
    public String getErrorTypeName(EngineError.ErrorType type) {
        if (isRussian()) {
            return switch (type) {
                case RENDERING -> "Ошибка рендеринга";
                case MODIFIER -> "Ошибка модификатора";
                case INCLUDE -> "Ошибка включения";
                case MARKDOWN -> "Ошибка Markdown";
                case HTML -> "Ошибка HTML";
                case IMAGE -> "Ошибка изображения";
                case OTHER -> "Прочая ошибка";
            };
        }
        return switch (type) {
            case RENDERING -> "Rendering Error";
            case MODIFIER -> "Modifier Error";
            case INCLUDE -> "Include Error";
            case MARKDOWN -> "Markdown Error";
            case HTML -> "HTML Error";
            case IMAGE -> "Image Error";
            case OTHER -> "Other Error";
        };
    }

    // ==================== Заголовки и метки ====================

    /**
     * Заголовок раздела ошибок в документе.
     */
    public String getErrorSectionTitle() {
        return isRussian() ? "Ошибки обработки шаблона" : "Template Processing Errors";
    }

    /**
     * Метка "строка" для привязки к параграфу в комментарии.
     */
    public String getLineLabel() {
        return isRussian() ? "строка" : "line";
    }

    /**
     * Метка "источник" в форматировании ошибки.
     */
    public String getSourceLabel() {
        return isRussian() ? "источник" : "source";
    }

    // ==================== Ошибки рендеринга Jinjava ====================

    /**
     * Префикс для сообщения об ошибке рендеринга Jinjava.
     */
    public String getRenderErrorPrefix() {
        return isRussian() ? "Ошибка рендеринга" : "Render error";
    }

    /**
     * Сообщение о неудачной обработке DOCX Jinjava.
     */
    public String getFailedToProcessDocx(String details) {
        String prefix = isRussian() ? "Не удалось обработать DOCX" : "Failed to process DOCX";
        return prefix + ": " + details;
    }

    // ==================== Стратегии ====================

    /**
     * Сообщение об ошибке выполнения стратегии.
     */
    public String getStrategyFailed(String strategyName, String details) {
        String prefix = isRussian()
            ? "Стратегия " + strategyName + " завершилась с ошибкой"
            : "Strategy " + strategyName + " failed";
        return prefix + ": " + details;
    }

    // ==================== Перевод сообщений Jinjava ====================

    /**
     * Переводит сообщение об ошибке Jinjava с английского на русский.
     * Если перевод не найден, возвращает оригинальное сообщение.
     */
    public String translateJinjavaError(String englishMessage) {
        if (englishMessage == null) {
            return null;
        }
        if (!isRussian()) {
            return englishMessage;
        }

        // Пробуем точные совпадения сначала
        String trimmed = englishMessage.trim();

        // Reference 'xxx' is undefined (с кавычками)
        if (trimmed.matches("Reference\\s+'[^']+'\\s+is\\s+undefined\\.?")) {
            return trimmed.replaceAll("Reference\\s+'([^']+)'\\s+is\\s+undefined\\.?", "Ссылка на '$1' не определена");
        }
        // Reference "xxx" is undefined (с двойными кавычками)
        if (trimmed.matches("Reference\\s+\"[^\"]+\"\\s+is\\s+undefined\\.?")) {
            return trimmed.replaceAll("Reference\\s+\"([^\"]+)\"\\s+is\\s+undefined\\.?", "Ссылка на \"$1\" не определена");
        }
        // xxx has no such function
        if (trimmed.matches("\\S+\\s+has\\s+no\\s+such\\s+function\\.?")) {
            return trimmed.replaceAll("(\\S+)\\s+has\\s+no\\s+such\\s+function\\.?", "'$1' не является функцией");
        }
        // Unknown token found: xxx
        if (trimmed.matches("Unknown\\s+token\\s+found\\s*:\\s*.+")) {
            return trimmed.replaceAll("Unknown\\s+token\\s+found\\s*:\\s*(.+)", "Неизвестный токен: $1");
        }
        // Unknown token: xxx
        if (trimmed.matches("Unknown\\s+token\\s*:\\s*.+")) {
            return trimmed.replaceAll("Unknown\\s+token\\s*:\\s*(.+)", "Неизвестный токен: $1");
        }
        // Cannot parse xxx
        if (trimmed.matches("Cannot\\s+parse\\s+.+")) {
            return trimmed.replaceAll("Cannot\\s+parse\\s+(.+)", "Не удалось разобрать: $1");
        }
        // Expected xxx
        if (trimmed.matches("Expected\\s+.+")) {
            return trimmed.replaceAll("Expected\\s+(.+)", "Ожидалось: $1");
        }
        // xxx is not defined
        if (trimmed.matches("\\S+\\s+is\\s+not\\s+defined\\.?")) {
            return trimmed.replaceAll("(\\S+)\\s+is\\s+not\\s+defined\\.?", "'$1' не определена");
        }

        // Если не нашли специальный паттерн, оборачиваем общим префиксом
        return englishMessage;
    }
}