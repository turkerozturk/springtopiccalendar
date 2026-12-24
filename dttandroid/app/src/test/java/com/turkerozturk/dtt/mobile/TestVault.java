package com.turkerozturk.dtt.mobile;

import org.robolectric.RuntimeEnvironment;
import org.robolectric.util.ReflectionHelpers;

import javax.crypto.KeyGenerator;

final class TestVault {
    private TestVault() {}

    static DeviceVault fresh() throws Exception {
        // Robolectric can retain the process singleton while replacing its Application between tests.
        var app = RuntimeEnvironment.getApplication();
        app.getSharedPreferences("display", 0).edit().clear().commit();
        DeviceVault previous = ReflectionHelpers.getStaticField(DeviceVault.class, "instance");
        if (previous != null) previous.close();
        ReflectionHelpers.setStaticField(DeviceVault.class, "instance", null);
        app.deleteDatabase("local.db");
        DeviceVault vault = DeviceVault.open(app);
        // The host JVM has no Android KeyStore. Exercise real AES-GCM with a test-only key.
        KeyGenerator generator = KeyGenerator.getInstance("AES", "SunJCE");
        generator.init(256);
        ReflectionHelpers.setField(vault, "secret", generator.generateKey());
        return vault;
    }
}
