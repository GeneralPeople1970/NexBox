package top.niunaijun.blackbox.fake.device;

public class DeviceSpoofProfile {
    public final String manufacturer;
    public final String brand;
    public final String model;
    public final String device;
    public final String product;
    public final String fingerprint;
    public final String serial;
    public final String androidId;
    public final String imei;
    public final String macAddress;
    public final String oaid;

    public DeviceSpoofProfile(
            String manufacturer,
            String brand,
            String model,
            String device,
            String product,
            String fingerprint,
            String serial,
            String androidId
    ) {
        this(manufacturer, brand, model, device, product, fingerprint, serial, androidId, null, null, null);
    }

    public DeviceSpoofProfile(
            String manufacturer,
            String brand,
            String model,
            String device,
            String product,
            String fingerprint,
            String serial,
            String androidId,
            String imei,
            String macAddress,
            String oaid
    ) {
        this.manufacturer = manufacturer;
        this.brand = brand;
        this.model = model;
        this.device = device;
        this.product = product;
        this.fingerprint = fingerprint;
        this.serial = serial;
        this.androidId = androidId;
        this.imei = imei != null ? imei : "86" + Math.abs(androidId.hashCode()) % 10000000000000L;
        this.macAddress = macAddress != null ? macAddress : "02:00:00:00:00:00";
        this.oaid = oaid != null ? oaid : java.util.UUID.randomUUID().toString();
    }
}
