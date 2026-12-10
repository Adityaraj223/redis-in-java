package com.jredis;

import java.util.Locale;
import java.util.Scanner;

public class Main {
    public static void main(String[] args) {
        KeyValueStore store = new KeyValueStore();
        System.out.println("JRedis | SET key value, GET key, DEL key, EXISTS key, EXIT");
        try (Scanner input = new Scanner(System.in)) {
            while (true) {
                System.out.print("jredis> ");
                System.out.flush();
                if (!input.hasNextLine()) {
                    break;
                }
                String line = input.nextLine().stripLeading();
                if (line.stripTrailing().equalsIgnoreCase("EXIT")) {
                    break;
                }
                if (!line.isEmpty()) {
                    try {
                        System.out.println(execute(store, line));
                    } catch (UnsupportedOperationException incomplete) {
                        System.out.println(incomplete.getMessage());
                    }
                }
            }
        }
    }

    static String execute(KeyValueStore store, String line) {
        String[] parts = line.split("\\s+", 3);
        String command = parts[0].toUpperCase(Locale.ROOT);
        if (command.equals("SET")) {
            if (parts.length != 3 || parts[1].isEmpty()) {
                return "Usage: SET key value";
            }
            store.set(parts[1], parts[2]);
            return "OK";
        }
        if (!command.equals("GET") && !command.equals("DEL") && !command.equals("EXISTS")) {
            return "Unknown command: " + command;
        }
        if (parts.length < 2 || parts[1].isEmpty() || (parts.length == 3 && !parts[2].isBlank())) {
            return "Usage: " + command + " key";
        }
        String key = parts[1];
        if (command.equals("GET")) {
            String value = store.get(key);
            return value == null ? "(nil)" : "\"" + value + "\"";
        }
        boolean result = command.equals("DEL") ? store.del(key) : store.exists(key);
        return result ? "1" : "0";
    }
}
