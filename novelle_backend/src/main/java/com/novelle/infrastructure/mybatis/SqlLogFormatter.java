package com.novelle.infrastructure.mybatis;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.apache.ibatis.reflection.MetaObject;
import org.apache.ibatis.reflection.SystemMetaObject;

/**
 * Pure text helpers of {@link SqlLogInterceptor}: tidies the SQL MyBatis built, puts the parameter values in
 * place of the {@code ?} markers (so the statement can be pasted into SSMS) and draws the returned rows as a
 * text table. Nothing here touches the database.
 */
final class SqlLogFormatter {

    static final String NULL = "NULL";
    private static final String ELLIPSIS = "…";

    private SqlLogFormatter() {
    }

    /**
     * Removes the blank lines that dynamic SQL ({@code <if>}, {@code <where>}) leaves behind and the indentation
     * the statement has inside the XML file, keeping the relative indentation of its lines.
     */
    static String tidy(String sql) {
        List<String> lines = sql.replace("\r", "").replace("\t", "    ").lines()
                .map(String::stripTrailing)
                .filter(line -> !line.isBlank())
                .toList();
        int indent = lines.stream().mapToInt(SqlLogFormatter::leadingSpaces).min().orElse(0);
        return String.join("\n", lines.stream().map(line -> line.substring(indent)).toList());
    }

    /** Replaces each {@code ?} outside string literals with the matching value, written as a T-SQL literal. */
    static String inline(String sql, List<?> values, int maxLength) {
        StringBuilder out = new StringBuilder(sql.length() + 16 * values.size());
        int next = 0;
        boolean inString = false;
        for (int i = 0; i < sql.length(); i++) {
            char c = sql.charAt(i);
            if (c == '\'') {
                inString = !inString;
            }
            if (c == '?' && !inString && next < values.size()) {
                out.append(literal(values.get(next++), maxLength));
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    /** Text written into the SQL as it is (e.g. {@code @x OUTPUT} for an OUT parameter). */
    record Raw(String sql) {
    }

    /** A parameter value as it would be written in T-SQL; long text is cut and its length shown. */
    static String literal(Object value, int maxLength) {
        if (value == null) {
            return NULL;
        }
        if (value instanceof Raw raw) {
            return raw.sql();
        }
        if (value instanceof Boolean b) {
            return b ? "1" : "0";
        }
        if (value instanceof Number) {
            return value.toString();
        }
        if (value instanceof byte[] bytes) {
            return "0x" + cut(HexFormat.of().withUpperCase().formatHex(bytes), maxLength);
        }
        if (value instanceof RowVersion rv) {
            return "0x" + HexFormat.of().withUpperCase().formatHex(rv.toBytes());
        }
        if (value instanceof Collection<?> c) {
            return "/* " + c.size() + " items */";
        }
        if (value instanceof Enum<?> e) {
            return "N'" + e.name() + "'";
        }
        if (value instanceof TemporalAccessor || value instanceof Date) {
            return "'" + value + "'";
        }
        if (value instanceof CharSequence || value instanceof Character || value instanceof UUID) {
            String text = value.toString();
            String shown = text.length() > maxLength
                    ? flat(text.substring(0, maxLength)) + ELLIPSIS + " (" + text.length() + " chars)"
                    : flat(text);
            return "N'" + shown.replace("'", "''") + "'";
        }
        return "/* " + value.getClass().getSimpleName() + " */";
    }

    /**
     * The rows a mapper returned, as a text table: one column per property (record components, or fields with
     * a getter, in declaration order), at most {@code maxRows} rows and {@code maxWidth} characters per cell.
     */
    static List<String> table(List<?> rows, int maxRows, int maxWidth) {
        List<Map<String, Object>> shown = rows.stream().limit(maxRows).map(SqlLogFormatter::columns).toList();
        Set<String> headers = new LinkedHashSet<>();
        shown.forEach(row -> headers.addAll(row.keySet()));
        List<String> names = new ArrayList<>(headers);

        List<List<String>> cells = shown.stream()
                .map(row -> names.stream().map(n -> cell(row.get(n), maxWidth)).toList())
                .toList();
        int[] widths = new int[names.size()];
        for (int c = 0; c < names.size(); c++) {
            widths[c] = width(names.get(c));
            for (List<String> row : cells) {
                widths[c] = Math.max(widths[c], width(row.get(c)));
            }
        }

        List<String> out = new ArrayList<>();
        String border = border(widths);
        out.add(border);
        out.add(line(names, widths));
        out.add(border);
        cells.forEach(row -> out.add(line(row, widths)));
        out.add(border);
        if (rows.size() > maxRows) {
            out.add("… " + (rows.size() - maxRows) + " more row(s) not shown");
        }
        return out;
    }

    /** One returned object as column name → value. Scalars (count, id, text) become a single column. */
    static Map<String, Object> columns(Object row) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (row == null || isScalar(row)) {
            out.put("value", row);
        } else if (row instanceof Map<?, ?> map) {
            map.forEach((k, v) -> out.put(String.valueOf(k), v));
        } else if (row.getClass().isRecord()) {
            for (RecordComponent rc : row.getClass().getRecordComponents()) {
                out.put(rc.getName(), read(row, rc));
            }
        } else {
            MetaObject meta = SystemMetaObject.forObject(row);
            for (String name : propertyOrder(row.getClass(), meta)) {
                out.put(name, meta.getValue(name));
            }
        }
        return out;
    }

    private static List<String> propertyOrder(Class<?> type, MetaObject meta) {
        List<Class<?>> hierarchy = new ArrayList<>();
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            hierarchy.addFirst(c);
        }
        Set<String> names = new LinkedHashSet<>();
        for (Class<?> c : hierarchy) {
            for (Field f : c.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers()) && meta.hasGetter(f.getName())) {
                    names.add(f.getName());
                }
            }
        }
        names.addAll(List.of(meta.getGetterNames()));      // getters without a field of the same name
        return new ArrayList<>(names);
    }

    private static Object read(Object row, RecordComponent rc) {
        try {
            return rc.getAccessor().invoke(row);
        } catch (ReflectiveOperationException e) {
            return "?";
        }
    }

    private static boolean isScalar(Object value) {
        return value instanceof CharSequence || value instanceof Number || value instanceof Boolean
                || value instanceof Character || value instanceof Enum<?> || value instanceof TemporalAccessor
                || value instanceof Date || value instanceof UUID || value instanceof byte[]
                || value instanceof RowVersion;
    }

    private static String cell(Object value, int maxWidth) {
        String text;
        if (value == null) {
            text = NULL;
        } else if (value instanceof Collection<?> c) {
            text = "[" + c.size() + " items]";
        } else if (value instanceof byte[] bytes) {
            text = "0x" + HexFormat.of().withUpperCase().formatHex(bytes);
        } else if (value instanceof RowVersion rv) {
            text = "0x" + HexFormat.of().withUpperCase().formatHex(rv.toBytes());
        } else if (isScalar(value)) {
            text = flat(value.toString());
        } else {
            text = "{" + value.getClass().getSimpleName() + "}";
        }
        return cut(text, maxWidth);
    }

    private static String line(List<String> values, int[] widths) {
        StringBuilder sb = new StringBuilder("|");
        for (int c = 0; c < widths.length; c++) {
            String v = values.get(c);
            sb.append(' ').append(v).append(" ".repeat(widths[c] - width(v))).append(" |");
        }
        return sb.toString();
    }

    private static String border(int[] widths) {
        StringBuilder sb = new StringBuilder("+");
        for (int w : widths) {
            sb.append("-".repeat(w + 2)).append('+');
        }
        return sb.toString();
    }

    private static String cut(String text, int max) {
        if (width(text) <= max) {
            return text;
        }
        return text.substring(0, text.offsetByCodePoints(0, Math.max(max - 1, 0))) + ELLIPSIS;
    }

    private static String flat(String text) {
        return text.replaceAll("\\s+", " ").strip();
    }

    private static int width(String text) {
        return text.codePointCount(0, text.length());
    }

    private static int leadingSpaces(String line) {
        int n = 0;
        while (n < line.length() && line.charAt(n) == ' ') {
            n++;
        }
        return n;
    }
}
