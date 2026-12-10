package com.jredis;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class KeyValueStoreTest {
    private final KeyValueStore store = new KeyValueStore();

    @Test
    void newStoreHasNoKeys() {
        assertFalse(store.exists("name"));
        assertNull(store.get("name"));
        assertFalse(store.del("name"));
    }

    @Test
    void readingAKeyTwicePreservesItsValue() {
        store.set("name", "Aditya");
        assertEquals("Aditya", store.get("name"));
        assertEquals("Aditya", store.get("name"));
    }

    @Test
    void overwritingOneKeyPreservesOtherKeys() {
        store.set("language", "Java");
        store.set("Language", "Hindi");
        store.set("language", "Rust");
        assertEquals("Rust", store.get("language"));
        assertEquals("Hindi", store.get("Language"));
    }

    @Test
    void deletingTwiceReportsTrueThenFalse() {
        store.set("name", "Aditya");
        assertTrue(store.del("name"));
        assertFalse(store.exists("name"));
        assertNull(store.get("name"));
        assertFalse(store.del("name"));
    }

    @Test
    void emptyValueStillHasAKey() {
        store.set("note", "");
        assertTrue(store.exists("note"));
        assertEquals("", store.get("note"));
        assertTrue(store.del("note"));
    }

    @Test
    void separateDatabasesHaveSeparateKeys() {
        store.set("name", "Aditya");
        assertNull(new KeyValueStore().get("name"));
    }

    @Test
    void terminalChecksArgumentsBeforeCallingTheStore() {
        assertEquals("Usage: SET key value", Main.execute(store, "SET name"));
        assertEquals("Usage: GET key", Main.execute(store, "GET name extra"));
        assertEquals("Usage: DEL key", Main.execute(store, "DEL"));
        assertEquals("Usage: EXISTS key", Main.execute(store, "EXISTS"));
        assertEquals("Unknown command: UNKNOWN", Main.execute(store, "unknown"));
    }

    @Test
    void terminalRunsTheFourCommandsAgainstOneStore() {
        assertEquals("OK", Main.execute(store, "set name Aditya Raj"));
        assertEquals("\"Aditya Raj\"", Main.execute(store, "GET name"));
        assertEquals("1", Main.execute(store, "EXISTS name"));
        assertEquals("1", Main.execute(store, "DEL name"));
        assertEquals("0", Main.execute(store, "DEL name"));
        assertEquals("(nil)", Main.execute(store, "GET name"));
    }
}
