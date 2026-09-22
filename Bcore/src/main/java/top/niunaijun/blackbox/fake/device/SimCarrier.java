package top.niunaijun.blackbox.fake.device;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.json.JSONException;
import org.json.JSONObject;

/** Small, explicit operator presets. MNC is a string so leading zeros are not lost. */
public final class SimCarrier {
    public final String countryIso, dialCode, mcc, mnc, name;
    public static final List<SimCarrier> PRESETS = Collections.unmodifiableList(Arrays.asList(
            new SimCarrier("cn", "86", "460", "00", "China Mobile"),
            new SimCarrier("cn", "86", "460", "01", "China Unicom"),
            new SimCarrier("cn", "86", "460", "11", "China Telecom"),
            new SimCarrier("hk", "852", "454", "12", "China Mobile HK"),
            new SimCarrier("tw", "886", "466", "92", "Chunghwa Telecom"),
            new SimCarrier("us", "1", "310", "260", "T-Mobile US"),
            new SimCarrier("gb", "44", "234", "15", "Vodafone UK"),
            new SimCarrier("jp", "81", "440", "10", "NTT DOCOMO")));

    public SimCarrier(String countryIso, String dialCode, String mcc, String mnc, String name) {
        this.countryIso = countryIso.toLowerCase(Locale.ROOT);
        this.dialCode = dialCode;
        this.mcc = mcc;
        this.mnc = mnc;
        this.name = name;
    }

    public String numeric() { return mcc + mnc; }
    public String label() { return name + " (" + countryIso.toUpperCase(Locale.ROOT) + ", +" + dialCode + ", " + numeric() + ")"; }
    public boolean isValid() {
        if (!countryIso.matches("[a-z]{2}") || !dialCode.matches("[1-9][0-9]{0,2}")
                || !mcc.matches("[0-9]{3}") || !mnc.matches("[0-9]{2,3}") || name.trim().isEmpty()) return false;
        for (SimCarrier known : PRESETS) {
            if (known.countryIso.equals(countryIso) && !known.dialCode.equals(dialCode)) return false;
            if (known.mcc.equals(mcc) && !known.countryIso.equals(countryIso)) return false;
        }
        return true;
    }
    JSONObject toJson() throws JSONException {
        return new JSONObject().put("country", countryIso).put("dialCode", dialCode)
                .put("mcc", mcc).put("mnc", mnc).put("name", name);
    }
    static SimCarrier fromJson(JSONObject value) throws JSONException {
        return new SimCarrier(value.getString("country"), value.getString("dialCode"),
                value.getString("mcc"), value.getString("mnc"), value.getString("name"));
    }
}
