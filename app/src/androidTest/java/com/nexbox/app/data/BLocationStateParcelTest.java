package com.nexbox.app.data;

import android.os.Parcel;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import com.nexbox.core.entity.location.BLocation;
import com.nexbox.core.entity.location.BLocationState;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Pure Parcel round trips: no guest, user, device-location or persistent-state changes. */
@RunWith(AndroidJUnit4.class)
public class BLocationStateParcelTest {
    @Test public void snapshotPreservesAllSixLocationFields() {
        BLocation expected = BLocation.createValue(23.4, 112.5, 321.6, 4.5f, 123.4f, 8.9f);
        BLocationState original = new BLocationState("fixture.app", 2, expected, true);
        Parcel parcel = Parcel.obtain();
        try {
            original.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            BLocationState copy = BLocationState.CREATOR.createFromParcel(parcel);
            assertEquals(original.packageName, copy.packageName);
            assertEquals(original.pattern, copy.pattern);
            assertTrue(copy.eligible);
            assertTrue(expected.sameValueAs(copy.location));
            assertEquals(0, parcel.dataAvail());
        } finally {
            parcel.recycle();
        }
    }

    @Test public void closedStateKeepsANullRawLocation() {
        Parcel parcel = Parcel.obtain();
        try {
            new BLocationState("fixture.app", 0, null, false).writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            BLocationState copy = BLocationState.CREATOR.createFromParcel(parcel);
            assertNull(copy.location);
            assertFalse(copy.eligible);
            assertEquals(0, parcel.dataAvail());
        } finally {
            parcel.recycle();
        }
    }
}
