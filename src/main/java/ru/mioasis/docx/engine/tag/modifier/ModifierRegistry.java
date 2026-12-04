package ru.mioasis.docx.engine.tag.modifier;

import java.util.HashMap;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;

/**
 * Реестр модификаторов.
 * Хранит все доступные модификаторы и позволяет находить их по имени.
 */
@Slf4j
public class ModifierRegistry {
    
    private final Map<String, Modifier> modifiers = new HashMap<>();
    
    public ModifierRegistry() {
        // Регистрируем все модификаторы
        register(new EmptyModifier());
        register(new DateModifier());
        register(new CoalesceModifier());
        register(new FormatModifier());
        register(new JoinModifier());
        register(new HideModifier());
        register(new RoundModifier());
        register(new CapitalizeModifier());
        register(new UpperModifier());
        register(new LowerModifier());
        
        log.debug("Registered {} modifiers", modifiers.size());
    }
    
    /**
     * Регистрирует модификатор
     */
    private void register(Modifier modifier) {
        modifiers.put(modifier.getName().toLowerCase(), modifier);
        log.debug("Registered modifier: {}", modifier.getName());
    }
    
    /**
     * Находит модификатор по имени
     */
    public Modifier resolve(String name) {
        Modifier modifier = modifiers.get(name.toLowerCase());
        if (modifier == null) {
            log.warn("Unknown modifier: {}", name);
        }
        return modifier;
    }
    
    /**
     * Проверяет, зарегистрирован ли модификатор
     */
    public boolean isRegistered(String name) {
        return modifiers.containsKey(name.toLowerCase());
    }
}