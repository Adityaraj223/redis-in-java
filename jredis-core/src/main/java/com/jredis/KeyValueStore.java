package com.jredis;

import java.util.HashMap;

public class KeyValueStore {
    private final HashMap<String, String> entries = new HashMap<>();

    /** Store the value, replacing any previous value under the same key. */
    public void set(String key, String value) {
        entries.put(key, value);
    }

    /** Return the stored value, or null if the key is missing. */
    public String get(String key) {
        return entries.get(key);
    }

    /** Remove the key. Return true only if the key existed. */
    public boolean del(String key) {
        return entries.remove(key) != null;
    }

    /** Report whether the key exists, including keys holding an empty string. */
    public boolean exists(String key) {
        return entries.containsKey(key);
    }
}
