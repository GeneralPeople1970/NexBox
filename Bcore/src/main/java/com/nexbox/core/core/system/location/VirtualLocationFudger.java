/*
 * Copyright (C) 2020 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.nexbox.core.core.system.location;

import android.location.Location;
import android.os.SystemClock;

import java.security.SecureRandom;
import java.util.Random;

/** AOSP Android 12-16 legacy coarse-location offset and grid algorithm. */
final class VirtualLocationFudger {
    private static final float MIN_ACCURACY_M = 200.0f;
    private static final long OFFSET_UPDATE_INTERVAL_MS = 60L * 60L * 1000L;
    private static final double CHANGE_PER_INTERVAL = 0.03;
    private static final double NEW_WEIGHT = CHANGE_PER_INTERVAL;
    private static final double OLD_WEIGHT = Math.sqrt(1 - NEW_WEIGHT * NEW_WEIGHT);
    private static final int APPROXIMATE_METERS_PER_DEGREE_AT_EQUATOR = 111_000;
    private static final double MAX_LATITUDE =
            90.0 - (1.0 / APPROXIMATE_METERS_PER_DEGREE_AT_EQUATOR);

    private final float accuracyM;
    private final Random random = new SecureRandom();
    private double latitudeOffsetM;
    private double longitudeOffsetM;
    private long nextUpdateRealtimeMs;

    VirtualLocationFudger(float accuracyM) {
        this.accuracyM = Math.max(accuracyM, MIN_ACCURACY_M);
        resetOffsets();
    }

    synchronized Location createCoarse(Location fine) {
        updateOffsets();

        Location coarse = new Location(fine);
        coarse.removeBearing();
        coarse.removeSpeed();
        coarse.removeAltitude();
        coarse.setExtras(null);

        double latitude = wrapLatitude(coarse.getLatitude());
        double longitude = wrapLongitude(coarse.getLongitude());
        longitude += wrapLongitude(metersToDegreesLongitude(longitudeOffsetM, latitude));
        latitude += wrapLatitude(metersToDegreesLatitude(latitudeOffsetM));

        double latitudeGranularity = metersToDegreesLatitude(accuracyM);
        latitude = wrapLatitude(Math.round(latitude / latitudeGranularity) * latitudeGranularity);
        double longitudeGranularity = metersToDegreesLongitude(accuracyM, latitude);
        longitude = wrapLongitude(Math.round(longitude / longitudeGranularity) * longitudeGranularity);

        coarse.setLatitude(latitude);
        coarse.setLongitude(longitude);
        coarse.setAccuracy(Math.max(accuracyM, coarse.getAccuracy()));
        return coarse;
    }

    private void resetOffsets() {
        latitudeOffsetM = nextRandomOffset();
        longitudeOffsetM = nextRandomOffset();
        nextUpdateRealtimeMs = SystemClock.elapsedRealtime() + OFFSET_UPDATE_INTERVAL_MS;
    }

    private void updateOffsets() {
        long now = SystemClock.elapsedRealtime();
        if (now < nextUpdateRealtimeMs) return;
        latitudeOffsetM = OLD_WEIGHT * latitudeOffsetM + NEW_WEIGHT * nextRandomOffset();
        longitudeOffsetM = OLD_WEIGHT * longitudeOffsetM + NEW_WEIGHT * nextRandomOffset();
        nextUpdateRealtimeMs = now + OFFSET_UPDATE_INTERVAL_MS;
    }

    private double nextRandomOffset() {
        return random.nextGaussian() * (accuracyM / 4.0);
    }

    private static double wrapLatitude(double latitude) {
        if (latitude > MAX_LATITUDE) return MAX_LATITUDE;
        if (latitude < -MAX_LATITUDE) return -MAX_LATITUDE;
        return latitude;
    }

    private static double wrapLongitude(double longitude) {
        longitude %= 360.0;
        if (longitude >= 180.0) longitude -= 360.0;
        if (longitude < -180.0) longitude += 360.0;
        return longitude;
    }

    private static double metersToDegreesLatitude(double distance) {
        return distance / APPROXIMATE_METERS_PER_DEGREE_AT_EQUATOR;
    }

    private static double metersToDegreesLongitude(double distance, double latitude) {
        return distance / APPROXIMATE_METERS_PER_DEGREE_AT_EQUATOR
                / Math.cos(Math.toRadians(latitude));
    }
}
