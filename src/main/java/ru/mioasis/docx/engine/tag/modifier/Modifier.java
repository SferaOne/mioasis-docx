package ru.mioasis.docx.engine.tag.modifier;

/**
 * Интерфейс для модификаторов значений.
 * Модификатор — это функция, которая принимает аргумент и возвращает преобразованное значение.
 * 
 * Аргумент уже содержит подставленные значения от Jinjava.
 * Например: {%fn empty({{userName}}) %} → apply("John", data)
 */
public interface Modifier {
    
    /**
     * Имя модификатора (используется в шаблоне: {%fn modifierName(args) %})
     */
    String getName();
    
    /**
     * Применяет модификатор к аргументу.
     * 
     * @param arg аргумент модификатора (уже с подставленными значениями)
     * @param data данные контекста шаблона
     * @return преобразованное значение
     */
    String apply(String arg, java.util.Map<String, Object> data);
}