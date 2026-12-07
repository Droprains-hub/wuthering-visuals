package com.wuwa.config.manager.data;

import android.content.SharedPreferences;

import com.wuwa.config.manager.model.GameServer;
import com.wuwa.config.manager.model.QualityParameter;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.Map;

/** Per-server storage for the Root 方案 CVar overrides written by the parameter page. */
public final class QualityParameterStore {
    private static final String KEY_PREFIX = "quality_params_";

    private final SharedPreferences preferences;

    public QualityParameterStore(SharedPreferences preferences) {
        this.preferences = preferences;
        for (GameServer server : GameServer.values()) {
            Map<String, String> values = load(server);
            String distanceLod = values.remove("r.Kuro.SkeletalMesh.EnableKuroDistanceLOD");
            String distanceScale = values.remove("r.Kuro.SkeletalMesh.LODDistanceScale");
            boolean experimentalRemoved = values.keySet().removeIf(QualityParameter::isExperimentalOverride);
            if (distanceLod != null || distanceScale != null || experimentalRemoved) save(server, values);
        }
    }

    public Map<String, String> load(GameServer server) {
        Map<String, String> values = new LinkedHashMap<>();
        if (server == null) return values;
        String raw = preferences.getString(KEY_PREFIX + server.getPackageName(), null);
        if (raw == null || raw.isEmpty()) return values;
        try {
            JSONObject json = new JSONObject(raw);
            java.util.Iterator<String> keys = json.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                String value = json.optString(key, null);
                if (key != null && value != null && !value.isEmpty()) values.put(key, value);
            }
        } catch (JSONException ignored) {
            // A corrupted entry falls back to the payload defaults.
        }
        return values;
    }

    /** “清除修改”时连偏好一起清掉，否则下次打开 App 会把旧参数重新写回 params.txt。 */
    public void clear(GameServer server) {
        if (server == null) return;
        preferences.edit().remove(KEY_PREFIX + server.getPackageName()).apply();
    }

    public void save(GameServer server, Map<String, String> values) {
        if (server == null) return;
        JSONObject json = new JSONObject();
        try {
            for (Map.Entry<String, String> entry : values.entrySet()) {
                json.put(entry.getKey(), entry.getValue());
            }
        } catch (JSONException ignored) {
            return;
        }
        preferences.edit()
                .putString(KEY_PREFIX + server.getPackageName(), json.toString())
                .apply();
    }
}
