package com.nexbox.core.fake.device;

import android.content.Context;
import android.os.Build;
import android.util.JsonReader;
import android.util.JsonToken;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** JSON is the main catalogue; legacy build tuples are supplemental, unverified templates. */
public final class DeviceCatalog {
    private static volatile DeviceCatalog instance;
    public final List<Entry> entries;
    public final String warning;
    private final SecureRandom random = new SecureRandom();

    private DeviceCatalog(Context context) throws IOException, JSONException {
        Map<String, Template> templates = new HashMap<>();
        try (Reader reader = new InputStreamReader(context.getAssets().open("device-catalog/build-templates.json"), StandardCharsets.UTF_8)) {
            StringBuilder json = new StringBuilder();
            char[] buffer = new char[4096];
            int size;
            while ((size = reader.read(buffer)) != -1) json.append(buffer, 0, size);
            JSONArray array = new JSONArray(json.toString());
            for (int i = 0; i < array.length(); i++) {
                Template template = new Template(array.getJSONObject(i));
                templates.put(key(template.manufacturer, template.brand, template.device), template);
            }
        }
        List<Entry> loaded = new ArrayList<>();
        Set<String> seenIds = new HashSet<>(), matchedTemplates = new HashSet<>();
        String failure = "";
        // Stream the source to avoid creating one enormous JSONArray on the UI/guest thread.
        try (JsonReader reader = new JsonReader(new InputStreamReader(context.getAssets().open(
                "device-catalog/android-devices-catalog.json"), StandardCharsets.UTF_8))) {
            reader.beginArray();
            while (reader.hasNext()) {
                Map<String, String> fields = new HashMap<>();
                Map<String, List<String>> arrays = new HashMap<>();
                reader.beginObject();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    if (reader.peek() == JsonToken.NULL) { reader.nextNull(); continue; }
                    if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                        List<String> values = new ArrayList<>();
                        reader.beginArray();
                        while (reader.hasNext()) values.add(reader.nextString());
                        reader.endArray();
                        arrays.put(name, values);
                    } else if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                        reader.skipValue();
                    } else {
                        fields.put(name, reader.nextString());
                    }
                }
                reader.endObject();
                String identity = key(value(fields, "manufacturer"), value(fields, "brand"), value(fields, "device"));
                Template template = templates.get(identity);
                Entry entry = new Entry(fields, arrays, template, false);
                if (seenIds.add(entry.id)) loaded.add(entry);
                if (template != null) matchedTemplates.add(identity);
            }
            reader.endArray();
        } catch (IOException | IllegalStateException e) {
            loaded.clear();
            matchedTemplates.clear();
            failure = "Catalogue unavailable; only supplemental build templates are available";
        }
        // Preserve templates absent from the source, including differing OEM device codes.
        for (Map.Entry<String, Template> item : templates.entrySet()) {
            if (!matchedTemplates.contains(item.getKey())) {
                Template template = item.getValue();
                Map<String, String> fields = new HashMap<>();
                fields.put("manufacturer", template.manufacturer); fields.put("brand", template.brand);
                fields.put("device", template.device); fields.put("modelName", template.model); fields.put("formFactor", "Phone");
                loaded.add(new Entry(fields, Collections.emptyMap(), template, true));
            }
        }
        loaded.sort(Comparator.comparing((Entry entry) -> entry.manufacturer.toLowerCase(Locale.ROOT))
                .thenComparing(entry -> entry.modelName.toLowerCase(Locale.ROOT)).thenComparing(entry -> entry.id));
        entries = Collections.unmodifiableList(loaded);
        warning = failure;
    }

    /** Call on a worker thread: the first load parses the bundled catalogue. */
    public static DeviceCatalog get(Context context) {
        DeviceCatalog current = instance;
        if (current == null) synchronized (DeviceCatalog.class) {
            current = instance;
            if (current == null) {
                try { instance = current = new DeviceCatalog(context.getApplicationContext()); }
                catch (IOException | JSONException e) { throw new IllegalStateException("Could not load device catalogue", e); }
            }
        }
        return current;
    }

    public List<Entry> search(String query, boolean templatesOnly, boolean compatibleOnly) {
        String needle = query.trim().toLowerCase(Locale.ROOT);
        List<Entry> result = new ArrayList<>();
        for (Entry entry : entries) {
            if (!"Phone".equals(entry.formFactor) || (templatesOnly && entry.template == null)
                    || (compatibleOnly && !entry.matchesHostAbi())) continue;
            if (needle.isEmpty() || entry.searchText.contains(needle)) result.add(entry);
        }
        return result;
    }

    public Entry randomEntry(boolean includeBasic) {
        return randomEntry(includeBasic, null, null);
    }

    /** Prefer a different build tuple so an explicit randomization has a visible result. */
    public Entry randomEntry(boolean includeBasic, String currentManufacturer, String currentModel) {
        List<Entry> pool = search("", !includeBasic, true);
        if (pool.isEmpty()) throw new IllegalStateException("No compatible device candidate is available");
        List<Entry> alternatives = new ArrayList<>();
        for (Entry entry : pool) {
            String manufacturer = entry.template == null ? entry.manufacturer : entry.template.manufacturer;
            String model = entry.template == null ? entry.modelName : entry.template.model;
            if (!manufacturer.equals(currentManufacturer) || !model.equals(currentModel)) alternatives.add(entry);
        }
        if (!alternatives.isEmpty()) pool = alternatives;
        return pool.get(random.nextInt(pool.size()));
    }

    private static String key(String manufacturer, String brand, String device) {
        return (manufacturer.trim() + "|" + brand.trim() + "|" + device.trim()).toLowerCase(Locale.ROOT);
    }
    private static String value(Map<String, String> fields, String key) { return fields.containsKey(key) ? fields.get(key) : ""; }

    public static final class Template {
        public final String manufacturer, brand, model, device, product, fingerprint;
        Template(JSONObject value) throws JSONException {
            manufacturer = value.getString("manufacturer"); brand = value.getString("brand");
            model = value.getString("model"); device = value.getString("device");
            product = value.getString("product"); fingerprint = value.getString("fingerprint");
        }
    }

    public static final class Entry {
        public final String id, manufacturer, brand, modelName, device, formFactor, ram, processorName, gpu;
        public final List<String> abis, sdkVersions, screenSizes, screenDensities, openGlEsVersions;
        public final Template template;
        public final boolean supplementalOnly;
        private final String searchText;
        Entry(Map<String, String> fields, Map<String, List<String>> arrays, Template template, boolean supplementalOnly) {
            manufacturer = value(fields, "manufacturer"); brand = value(fields, "brand"); modelName = value(fields, "modelName");
            device = value(fields, "device"); formFactor = value(fields, "formFactor"); ram = value(fields, "ram");
            processorName = value(fields, "processorName"); gpu = value(fields, "gpu");
            abis = array(arrays, "abis"); sdkVersions = array(arrays, "sdkVersions");
            screenSizes = array(arrays, "screenSizes"); screenDensities = array(arrays, "screenDensities"); openGlEsVersions = array(arrays, "openGlEsVersions");
            this.template = template; this.supplementalOnly = supplementalOnly;
            id = "catalog:" + DeviceIdentifierGenerator.stableOaid(key(manufacturer, brand, device) + "|" + modelName
                    + "|" + formFactor + "|" + processorName + "|" + ram + "|" + sdkVersions + "|" + abis);
            searchText = (manufacturer + " " + brand + " " + modelName + " " + device + " " + processorName).toLowerCase(Locale.ROOT);
        }
        public boolean matchesHostAbi() {
            if (abis.isEmpty()) return true; // Legacy template: architecture unknown, not declared verified.
            for (String abi : Build.SUPPORTED_ABIS) if (abis.contains(abi)) return true;
            return false;
        }
        public boolean listsCurrentSdk() { return sdkVersions.contains(String.valueOf(Build.VERSION.SDK_INT)); }
        public String details() {
            return device + " · " + processorName + " · " + ram + "\n" + gpu
                    + "\nABI: " + abis + " · SDK: " + sdkVersions + "\n" + screenSizes + " · DPI: " + screenDensities;
        }
        private static List<String> array(Map<String, List<String>> arrays, String name) {
            List<String> value = arrays.get(name);
            return value == null ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(value));
        }
    }
}
