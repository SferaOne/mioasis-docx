package ru.mioasis.docx.engine.tag.jinjava;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Тесты для ChoiceStatementStrategy.
 * Проверяют трансформацию {% switch %}...{% endswitch %} в {% if %}...{% endif %}.
 */
class ChoiceStatementStrategyTest {

    /**
     * Тестирует метод transformSwitchToIf через рефлексию.
     */
    @Test
    void testTransformSwitchToIf() throws Exception {
        ChoiceStatementStrategy strategy = new ChoiceStatementStrategy();
        
        java.lang.reflect.Method method = ChoiceStatementStrategy.class
            .getDeclaredMethod("transformSwitchToIf", String.class);
        method.setAccessible(true);

        String input = "{% switch value %}{% case 25 %}twenty five{% case \"success\" %}success{% default %}other{% endswitch %}";
        String result = (String) method.invoke(strategy, input);

        System.out.println("Result:\n" + result);

        // Результат должен содержать if, elif, else, endif
        assertTrue(result.contains("{% if value == 25 %}"), "Должен содержать if с value == 25");
        assertTrue(result.contains("{% elif value == \"success\" %}"), "Должен содержать elif");
        assertTrue(result.contains("{% else %}"), "Должен содержать else");
        
        // Критично: должен быть ровно один endif
        int endifCount = countOccurrences(result, "{% endif %}");
        assertEquals(1, endifCount, "Должен быть ровно один {% endif %}, а не больше");
        
        // Контент должен быть на месте
        assertTrue(result.contains("twenty five"), "Должен содержать контент case 25");
        assertTrue(result.contains("success"), "Должен содержать контент case success");
        assertTrue(result.contains("other"), "Должен содержать контент default");
    }

    @Test
    void testTransformSwitchToIfMultipleCases() throws Exception {
        ChoiceStatementStrategy strategy = new ChoiceStatementStrategy();
        
        java.lang.reflect.Method method = ChoiceStatementStrategy.class
            .getDeclaredMethod("transformSwitchToIf", String.class);
        method.setAccessible(true);

        String input = "{% switch status %}{% case 1 %}one{% case 2 %}two{% case 3 %}three{% endswitch %}";
        String result = (String) method.invoke(strategy, input);

        System.out.println("Result:\n" + result);

        assertTrue(result.contains("{% if status == 1 %}"));
        assertTrue(result.contains("{% elif status == 2 %}"));
        assertTrue(result.contains("{% elif status == 3 %}"));
        
        int endifCount = countOccurrences(result, "{% endif %}");
        assertEquals(1, endifCount, "Должен быть ровно один {% endif %} для любого количества case");
    }

    @Test
    void testTransformSwitchToIfNoDefault() throws Exception {
        ChoiceStatementStrategy strategy = new ChoiceStatementStrategy();
        
        java.lang.reflect.Method method = ChoiceStatementStrategy.class
            .getDeclaredMethod("transformSwitchToIf", String.class);
        method.setAccessible(true);

        String input = "{% switch status %}{% case 1 %}one{% case 2 %}two{% endswitch %}";
        String result = (String) method.invoke(strategy, input);

        System.out.println("Result:\n" + result);

        assertTrue(result.contains("{% if status == 1 %}"));
        assertTrue(result.contains("{% elif status == 2 %}"));
        assertTrue(result.contains("{% else %}"));
        
        int endifCount = countOccurrences(result, "{% endif %}");
        assertEquals(1, endifCount, "Должен быть ровно один {% endif %}");
    }

    @Test
    void testTransformSwitchToIfEmptyContent() throws Exception {
        ChoiceStatementStrategy strategy = new ChoiceStatementStrategy();
        
        java.lang.reflect.Method method = ChoiceStatementStrategy.class
            .getDeclaredMethod("transformSwitchToIf", String.class);
        method.setAccessible(true);

        String input = "{% switch status %}{% case 1 %}{% else %}default{% endswitch %}";
        String result = (String) method.invoke(strategy, input);

        System.out.println("Result:\n" + result);

        assertTrue(result.contains("{% if status == 1 %}"));
        assertTrue(result.contains("{% else %}default"));
        
        int endifCount = countOccurrences(result, "{% endif %}");
        assertEquals(1, endifCount, "Должен быть ровно один {% endif %}");
    }

    @Test
    void testTransformSwitchToIfNoSwitch() throws Exception {
        ChoiceStatementStrategy strategy = new ChoiceStatementStrategy();
        
        java.lang.reflect.Method method = ChoiceStatementStrategy.class
            .getDeclaredMethod("transformSwitchToIf", String.class);
        method.setAccessible(true);

        String input = "no switch here, just {{ variable }}";
        String result = (String) method.invoke(strategy, input);

        assertEquals(input, result, "Если switch нет, результат должен быть равен вводу");
    }

    @Test
    void testTransformSwitchToIfWithWhitespace() throws Exception {
        ChoiceStatementStrategy strategy = new ChoiceStatementStrategy();
        
        java.lang.reflect.Method method = ChoiceStatementStrategy.class
            .getDeclaredMethod("transformSwitchToIf", String.class);
        method.setAccessible(true);

        String input = "{% switch value %}\n{% case 1 %}\n  content1\n{% case 2 %}\n  content2\n{% default %}\n  default\n{% endswitch %}";
        String result = (String) method.invoke(strategy, input);

        System.out.println("Result:\n" + result);

        assertTrue(result.contains("{% if value == 1 %}"));
        assertTrue(result.contains("content1"));
        assertTrue(result.contains("{% elif value == 2 %}"));
        assertTrue(result.contains("content2"));
        assertTrue(result.contains("{% else %}"));
        assertTrue(result.contains("default"));
        
        int endifCount = countOccurrences(result, "{% endif %}");
        assertEquals(1, endifCount, "Должен быть ровно один {% endif %}");
    }

    @Test
    void testTransformSwitchToIfWithDash() throws Exception {
        ChoiceStatementStrategy strategy = new ChoiceStatementStrategy();
        
        java.lang.reflect.Method method = ChoiceStatementStrategy.class
            .getDeclaredMethod("transformSwitchToIf", String.class);
        method.setAccessible(true);

        String input = "{%- switch value -%}{% case 1 %}one{% case 2 %}two{% endswitch %}";
        String result = (String) method.invoke(strategy, input);

        System.out.println("Result:\n" + result);

        assertTrue(result.contains("{% if value == 1 %}"));
        assertTrue(result.contains("{% elif value == 2 %}"));
        
        int endifCount = countOccurrences(result, "{% endif %}");
        assertEquals(1, endifCount, "Должен быть ровно один {% endif %}");
    }

    @Test
    void testTransformSwitchToIfMultipleSwitches() throws Exception {
        ChoiceStatementStrategy strategy = new ChoiceStatementStrategy();
        
        java.lang.reflect.Method method = ChoiceStatementStrategy.class
            .getDeclaredMethod("transformSwitchToIf", String.class);
        method.setAccessible(true);

        String input = "{% switch a %}{% case 1 %}a1{% endswitch %} middle {% switch b %}{% case 2 %}b2{% endswitch %}";
        String result = (String) method.invoke(strategy, input);

        System.out.println("Result:\n" + result);

        // Должно быть два switch преобразовано
        assertTrue(result.contains("{% if a == 1 %}"));
        assertTrue(result.contains("{% if b == 2 %}"));
        
        // В сумме должно быть ровно 2 endif (по одному на каждый switch)
        int endifCount = countOccurrences(result, "{% endif %}");
        assertEquals(2, endifCount, "Должно быть ровно два {% endif %} для двух switch блоков");
    }

    private int countOccurrences(String text, String substring) {
        int count = 0;
        int index = 0;
        while ((index = text.indexOf(substring, index)) != -1) {
            count++;
            index += substring.length();
        }
        return count;
    }
}
