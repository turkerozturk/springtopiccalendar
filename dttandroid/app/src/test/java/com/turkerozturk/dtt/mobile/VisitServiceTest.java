package com.turkerozturk.dtt.mobile;

import android.Manifest;
import android.content.Intent;
import android.location.Location;
import android.os.SystemClock;
import org.json.JSONArray;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.robolectric.Shadows.shadowOf;
import static com.turkerozturk.dtt.mobile.Json.obj;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {26,27,35})
public class VisitServiceTest {
    @Test public void selectedPlaceAndNotificationStop() throws Exception {
        DeviceVault vault = TestVault.fresh();
        var app = RuntimeEnvironment.getApplication();
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION);
        vault.put("active", obj("profile","home"));
        Journal j = new Journal(vault,"home");
        assertFalse(Visits.settings(j).optBoolean("on"));
        vault.put("geo/home",obj("on",true,"background",true,"selected",obj("1",true)));
        new CatalogCache(vault,"home").replace(obj("topics",new JSONArray().put(obj("id",1,"name","Park")),
                "places",obj("1",obj("latitude","41","longitude","29"))));
        var controller = Robolectric.buildService(VisitService.class).create();
        var service = controller.get();
        try {
            Intent intent = new Intent(app,VisitService.class).putExtra("profile","home");
            service.onStartCommand(intent,0,1);
            assertTrue(VisitService.running(j));
            Location l = new Location("gps");
            l.setLatitude(41);
            l.setLongitude(29);
            l.setAccuracy(5);
            SystemClock.sleep(100);
            l.setElapsedRealtimeNanos(SystemClock.elapsedRealtimeNanos());
            service.onLocationChanged(l);
            service.onLocationChanged(l);
            assertEquals(1,Journal.count(j.day(j.today()).optJSONObject("1")));
            service.onStartCommand(intent.setAction("stop"),0,2);
            assertFalse(Visits.settings(j).optBoolean("on"));
            assertFalse(VisitService.running(j));
        } finally { controller.destroy(); }
    }
}
