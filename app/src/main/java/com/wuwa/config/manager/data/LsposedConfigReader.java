package com.wuwa.config.manager.data;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Reads LSPosed's own module database (root only) to answer one question: is this app enabled
 * as an Xposed module and is the selected game inside its scope?
 *
 * <p>The schema has changed between LSPosed releases, so the reader introspects
 * {@code sqlite_master} and the per-table columns instead of hard-coding SQL. It understands the
 * current layout ({@code modules(mid,module_pkg_name,enabled)} + {@code scope(mid,app_pkg_name)})
 * as well as split module/state tables.</p>
 */
final class LsposedConfigReader {
    private LsposedConfigReader() {}

    /** 模块启用与作用域两项分开返回，供 UI 给出「未启用 / 未勾选作用域」的具体原因。 */
    static final class Flags {
        final boolean understood;
        final boolean enabled;
        final boolean scoped;

        Flags(boolean understood, boolean enabled, boolean scoped) {
            this.understood = understood;
            this.enabled = enabled;
            this.scoped = scoped;
        }
    }

    static Flags readFlags(File databaseFile, String modulePackage, String targetPackage) {
        SQLiteDatabase database = null;
        try {
            database = SQLiteDatabase.openDatabase(
                    databaseFile.getAbsolutePath(), null, SQLiteDatabase.OPEN_READWRITE);
            Map<String, List<String>> columns = new LinkedHashMap<>();
            try (Cursor cursor = database.rawQuery(
                    "SELECT name FROM sqlite_master WHERE type='table'", null)) {
                while (cursor.moveToNext()) {
                    String name = cursor.getString(0);
                    if (name != null && !name.startsWith("sqlite_")) {
                        columns.put(name, readColumns(database, name));
                    }
                }
            }
            if (columns.isEmpty()) return new Flags(false, false, false);
            boolean enabled = false;
            boolean scoped = false;
            boolean sawModule = false;
            for (Map.Entry<String, List<String>> entry : columns.entrySet()) {
                for (Row row : readRows(database, entry.getKey(), entry.getValue())) {
                    if (modulePackage.equals(row.text("module_pkg_name"))) {
                        sawModule = true;
                        Integer flag = row.intWhere(LsposedConfigReader::isEnabledColumn);
                        if (flag != null && flag == 1) enabled = true;
                    }
                    if (targetPackage.equals(row.text("app_pkg_name"))
                            && modulePackage.equals(row.text("module_pkg_name"))) {
                        scoped = true;
                    }
                }
            }
            if (!sawModule) {
                Long moduleId = findModuleId(database, columns, modulePackage);
                enabled = isEnabled(database, columns, modulePackage, moduleId);
                Boolean scopeResult = inScope(
                        database, columns, targetPackage, modulePackage, moduleId);
                scoped = Boolean.TRUE.equals(scopeResult);
            }
            return new Flags(true, enabled, scoped);
        } catch (Exception error) {
            return new Flags(false, false, false);
        } finally {
            if (database != null) {
                try {
                    database.close();
                } catch (Exception ignored) {
                    // Best effort; the copied database file is deleted by the caller.
                }
            }
        }
    }

    /** @return TRUE enabled + scoped, FALSE not enabled/scoped, null means schema not understood. */
    static Boolean isModuleEnabledFor(
            File databaseFile, String modulePackage, String targetPackage) {
        Flags flags = readFlags(databaseFile, modulePackage, targetPackage);
        if (!flags.understood) return null;
        return Boolean.valueOf(flags.enabled && flags.scoped);
    }

    private static List<String> readColumns(SQLiteDatabase database, String table) {
        List<String> columns = new ArrayList<>();
        try (Cursor cursor = database.rawQuery("PRAGMA table_info(\"" + table + "\")", null)) {
            int nameIndex = cursor.getColumnIndex("name");
            while (cursor.moveToNext()) {
                if (nameIndex >= 0) columns.add(cursor.getString(nameIndex));
            }
        }
        return columns;
    }

    private static Long findModuleId(
            SQLiteDatabase database,
            Map<String, List<String>> columns,
            String modulePackage) {
        for (Map.Entry<String, List<String>> entry : columns.entrySet()) {
            for (Row row : readRows(database, entry.getKey(), entry.getValue())) {
                if (!row.containsText(modulePackage)) continue;
                Long id = row.longWhere(name -> isIdColumn(name));
                if (id != null) return id;
            }
        }
        return null;
    }

    private static boolean isEnabled(
            SQLiteDatabase database,
            Map<String, List<String>> columns,
            String modulePackage,
            Long moduleId) {
        for (Map.Entry<String, List<String>> entry : columns.entrySet()) {
            for (Row row : readRows(database, entry.getKey(), entry.getValue())) {
                boolean matchesModule = row.containsText(modulePackage)
                        || (moduleId != null && row.hasLongValue(moduleId));
                if (!matchesModule) continue;
                Integer flag = row.intWhere(name -> isEnabledColumn(name));
                if (flag != null) {
                    if (flag == 1) return true;
                    if (flag == 0) return false;
                }
            }
        }
        return false;
    }

    private static Boolean inScope(
            SQLiteDatabase database,
            Map<String, List<String>> columns,
            String targetPackage,
            String modulePackage,
            Long moduleId) {
        boolean understood = false;
        for (Map.Entry<String, List<String>> entry : columns.entrySet()) {
            for (Row row : readRows(database, entry.getKey(), entry.getValue())) {
                if (!row.containsText(targetPackage)) continue;
                understood = true;
                if (moduleId != null && row.hasLongValue(moduleId)) return Boolean.TRUE;
                if (row.containsText(modulePackage)) return Boolean.TRUE;
            }
        }
        return understood ? Boolean.FALSE : null;
    }

    private static List<Row> readRows(
            SQLiteDatabase database, String table, List<String> columns) {
        List<Row> rows = new ArrayList<>();
        try (Cursor cursor = database.rawQuery("SELECT * FROM \"" + table + "\"", null)) {
            String[] names = cursor.getColumnNames();
            while (cursor.moveToNext()) {
                Row row = new Row();
                for (int index = 0; index < names.length; index++) {
                    switch (cursor.getType(index)) {
                        case Cursor.FIELD_TYPE_INTEGER:
                            row.putLong(names[index], cursor.getLong(index));
                            break;
                        case Cursor.FIELD_TYPE_STRING:
                            row.putText(names[index], cursor.getString(index));
                            break;
                        case Cursor.FIELD_TYPE_FLOAT:
                            row.putFloat(names[index], cursor.getFloat(index));
                            break;
                        default:
                            break;
                    }
                }
                rows.add(row);
            }
        }
        return rows;
    }

    private static boolean isIdColumn(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.equals("mid") || lower.equals("id") || lower.endsWith("_id");
    }

    private static boolean isEnabledColumn(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.contains("enabled") || lower.equals("enable") || lower.equals("state");
    }

    private interface FlagPredicate {
        boolean test(String name);
    }

    private static final class Row {
        private final Map<String, String> texts = new LinkedHashMap<>();
        private final Map<String, Long> longs = new LinkedHashMap<>();
        private final Map<String, Float> floats = new LinkedHashMap<>();

        void putText(String name, String value) {
            if (name != null && value != null) texts.put(name, value);
        }

        void putLong(String name, long value) {
            if (name != null) longs.put(name, value);
        }

        void putFloat(String name, float value) {
            if (name != null) floats.put(name, value);
        }

        boolean containsText(String value) {
            for (String text : texts.values()) {
                if (value.equals(text)) return true;
            }
            return false;
        }

        String text(String column) {
            return column == null ? null : texts.get(column);
        }

        boolean hasLongValue(long value) {
            for (Long stored : longs.values()) {
                if (stored != null && stored == value) return true;
            }
            return false;
        }

        Long longWhere(FlagPredicate predicate) {
            for (Map.Entry<String, Long> entry : longs.entrySet()) {
                if (predicate.test(entry.getKey())) return entry.getValue();
            }
            return null;
        }

        Integer intWhere(FlagPredicate predicate) {
            Long value = longWhere(predicate);
            return value == null ? null : (int) Math.min(Integer.MAX_VALUE, value);
        }
    }
}
