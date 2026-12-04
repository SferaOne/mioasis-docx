package ru.mioasis.docx;

import java.util.*;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
import ru.mioasis.docx.engine.tag.placeholder.PlaceholderStrategy;
import ru.mioasis.docx.engine.tag.loops.LoopStrategy;

/**
 * Unit тесты для стратегий обработки тегов
 */
class TagStrategyTests {
    
    @Test
    void testGetValueWithSimpleKey() {
        Map<String, Object> data = new HashMap<>();
        data.put("name", "John");
        
        Object result = PlaceholderStrategy.getValue(data, "name");
        assertEquals("John", result);
    }
    
    @Test
    void testGetValueWithNestedKey() {
        Map<String, Object> data = new HashMap<>();
        Map<String, Object> user = new HashMap<>();
        user.put("name", "John");
        user.put("age", 30);
        data.put("user", user);
        
        Object result = PlaceholderStrategy.getValue(data, "user.name");
        assertEquals("John", result);
        
        Object age = PlaceholderStrategy.getValue(data, "user.age");
        assertEquals(30, age);
    }
    
    @Test
    void testGetValueWithMissingKey() {
        Map<String, Object> data = new HashMap<>();
        data.put("name", "John");
        
        Object result = PlaceholderStrategy.getValue(data, "missing");
        assertNull(result);
    }
    
    @Test
    void testGetValueWithNestedMissingKey() {
        Map<String, Object> data = new HashMap<>();
        Map<String, Object> user = new HashMap<>();
        user.put("name", "John");
        data.put("user", user);
        
        Object result = PlaceholderStrategy.getValue(data, "user.missing");
        assertNull(result);
    }
    
    @Test
    void testGetValueWithNullData() {
        Object result = PlaceholderStrategy.getValue(null, "name");
        assertNull(result);
    }
    
    @Test
    void testGetValueWithEmptyPath() {
        Map<String, Object> data = new HashMap<>();
        data.put("name", "John");
        
        Object result = PlaceholderStrategy.getValue(data, "");
        assertNull(result);
    }
    
    @Test
    void testParseRowLoopTag() {
        String tag = "{%tr for item in items %}";
        LoopStrategy.LoopInfo info = LoopStrategy.parseLoopTag(tag);
        
        assertNotNull(info);
        assertEquals(LoopStrategy.LoopType.ROW, info.type());
        assertEquals("item", info.itemName());
        assertEquals("items", info.collectionPath());
    }
    
    @Test
    void testParseColumnLoopTag() {
        String tag = "{%tc for item in items %}";
        LoopStrategy.LoopInfo info = LoopStrategy.parseLoopTag(tag);
        
        assertNotNull(info);
        assertEquals(LoopStrategy.LoopType.COLUMN, info.type());
        assertEquals("item", info.itemName());
        assertEquals("items", info.collectionPath());
    }
    
    @Test
    void testParseLoopTagWithNestedCollection() {
        String tag = "{%tr for item in user.items %}";
        LoopStrategy.LoopInfo info = LoopStrategy.parseLoopTag(tag);
        
        assertNotNull(info);
        assertEquals(LoopStrategy.LoopType.ROW, info.type());
        assertEquals("item", info.itemName());
        assertEquals("user.items", info.collectionPath());
    }
    
    @Test
    void testParseInvalidTag() {
        String tag = "{% invalid tag %}";
        LoopStrategy.LoopInfo info = LoopStrategy.parseLoopTag(tag);
        
        assertNull(info);
    }
}
