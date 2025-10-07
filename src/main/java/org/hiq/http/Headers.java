package org.hiq.http;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.function.BiConsumer;

public class Headers implements Cloneable {

    public static final String CONNECTION = "Connection";

    private final HashMap<String, List<String>> hash;


    public Headers() {
        this.hash = new HashMap<>();
    }

    public boolean includeWord(String key, String word) {
        if (word.isEmpty()) return false;
        var values = hash.get(key);

        if (values != null) {
            return values.stream().anyMatch((value) ->
                    includesWordInHeaderValue(word.toLowerCase(), value.toLowerCase()));
        }
        return false;
    }

    private boolean includesWordInHeaderValue(String word, String value) {
        var offset = 0;
        while (true) {
            var start = value.indexOf(word, offset);
            if (start < 0) return false;
            offset = start + word.length();

            if (start > 0 && Character.isLetterOrDigit(value.charAt(start-1))) continue;
            if (start + word.length() < value.length() && Character.isLetterOrDigit(value.charAt(start + word.length()))) continue;
            return true;
        }
    }

    // Equivalent to []? method
    public String fetch(String key) {
        List<String> values = hash.get(key);
        if (values != null) return concat(values);
        return null;
    }

    // Equivalent to []= method
    public void set(String key, String value) {
        set(key, List.of(value));
    }

    // Equivalent to []= method
    public void set(String key, List<String> values) {
       checkInvalidHeaderContent(values);
       hash.put(key, values);
    }

    public boolean add(String key, String value) {
        if (!validValue(value)) return false;

        if (hash.containsKey(key))
            hash.get(key).add(value);
        else
            hash.put(key, List.of(value));

        return true;
    }

    public List<String> get(String key) {
        if (hash.containsKey(key))
            return hash.get(key);
        return null;
    }

    public boolean hasKey(String key) {
      return hash.containsKey(key);
    }

    private void checkInvalidHeaderContent(List<String> values) {
        values.forEach(this::checkInvalidHeaderContent);
    }

    private void checkInvalidHeaderContent(String value) {
        Character c = invalidValueChar(value);
        if (c != null) throw new IllegalArgumentException("Header content contains invalid character " + c);
    }

    private boolean validValue(String value) {
        return invalidValueChar(value) == null;
    }

    private Character invalidValueChar(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!validChar(c)) return c;
        }
        return null;
    }

    private boolean validChar(char c) {
        // According to RFC 7230, characters accepted as HTTP header
        // are '\t', ' ', all US-ASCII printable characters and
        // range from '\x80' to '\xff' (but the last is obsolete.)
        if (c == '\t') return true;
        return c >= ' ' && c <= 'ÿ' && c != '\u007f';
    }

    public String concat(String string) {
        return string;
    }

    public String concat(List<String> values) {
        return switch (values.size()) {
            case 0 -> "";
            case 1 -> values.getFirst();
            default -> String.join(",", values) ;
        };
    }

    public void forEach(BiConsumer<String, List<String>> action) {
        hash.forEach(action);
    }

    public void clear() {
        hash.clear();
    }

    @Override
    public String toString() {
        return toString(new StringBuilder()).toString();
    }

    public Appendable toString(Appendable io) {
        hash.forEach((key, value) -> {
            try {
                io.append(key)
                        .append(": ")
                        .append(concat(value))
                        .append("\r\n");
            } catch (IOException e) {
                // todo What happens here?
            }
        });
        return io;
    }

    @Override
    public Headers clone() {
        try {
            Headers clone = (Headers) super.clone();
            forEach(clone::set);
            return clone;
        } catch (CloneNotSupportedException e) {
            throw new AssertionError();
        }
    }
}
