/*
 * Copyright (c) 2010-2026 Contributors to the openHAB project
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.openhab.binding.tedee.internal.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.Mockito.mock;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.binding.tedee.internal.TedeeBindingConstants;
import org.openhab.binding.tedee.internal.api.TedeeDoorSensor;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

/**
 * Tests state updates performed by the Tedee door sensor handler.
 *
 * @author Alexander Goll - Initial contribution
 */
@NonNullByDefault
class TedeeDoorSensorHandlerTest {

    private static final int ACCESSORY_ID = 456;

    @Test
    void shouldPublishBatteryAndConnectedLock() {
        TestableTedeeDoorSensorHandler handler = new TestableTedeeDoorSensorHandler();
        TedeeDoorSensor sensor = new TedeeDoorSensor();
        sensor.id = ACCESSORY_ID;
        sensor.batteryLevel = 91;

        handler.updateAccessoryData(sensor, "Front door");

        assertEquals(new DecimalType(91), handler.batteryState);
        assertEquals(new StringType("Front door"), handler.connectedLockState);
    }

    @Test
    void shouldClearStaleBatteryAndConnectedLock() {
        TestableTedeeDoorSensorHandler handler = new TestableTedeeDoorSensorHandler();
        TedeeDoorSensor sensor = new TedeeDoorSensor();
        sensor.id = ACCESSORY_ID;
        sensor.batteryLevel = 91;
        handler.updateAccessoryData(sensor, "Front door");

        sensor.batteryLevel = null;
        handler.updateAccessoryData(sensor, null);

        assertEquals(UnDefType.UNDEF, handler.batteryState);
        assertEquals(UnDefType.UNDEF, handler.connectedLockState);
    }

    @Test
    void shouldMarkDoorSensorMissingFromAccountAsGone() {
        TestableTedeeDoorSensorHandler handler = new TestableTedeeDoorSensorHandler();

        handler.updateAccessoryMissing(ACCESSORY_ID);

        assertEquals(ThingStatusDetail.GONE, handler.lastDetail);
    }

    @Test
    void shouldIgnoreStateOfPreviouslyConfiguredDoorSensor() {
        TestableTedeeDoorSensorHandler handler = new TestableTedeeDoorSensorHandler();
        TedeeDoorSensor sensor = new TedeeDoorSensor();
        sensor.id = ACCESSORY_ID + 1;
        sensor.batteryLevel = 91;

        handler.updateAccessoryData(sensor, "Front door");
        handler.updateAccessoryMissing(ACCESSORY_ID + 1);

        assertEquals(UnDefType.UNDEF, handler.batteryState);
        assertNotEquals(ThingStatusDetail.GONE, handler.lastDetail);
    }

    @Test
    void shouldIgnoreStateAfterDispose() {
        TestableTedeeDoorSensorHandler handler = new TestableTedeeDoorSensorHandler();
        TedeeDoorSensor sensor = new TedeeDoorSensor();
        sensor.id = ACCESSORY_ID;
        sensor.batteryLevel = 91;

        handler.dispose();
        handler.updateAccessoryData(sensor, "Front door");

        assertEquals(UnDefType.UNDEF, handler.batteryState);
    }

    private static final class TestableTedeeDoorSensorHandler extends TedeeDoorSensorHandler {
        private State batteryState = UnDefType.UNDEF;
        private State connectedLockState = UnDefType.UNDEF;
        private @Nullable ThingStatusDetail lastDetail;

        TestableTedeeDoorSensorHandler() {
            super(mock(Thing.class));
            initialize();
        }

        @Override
        protected int configuredAccessoryId() {
            return ACCESSORY_ID;
        }

        @Override
        protected void updateState(String channelId, State state) {
            if (TedeeBindingConstants.C_BATTERY.equals(channelId)) {
                batteryState = state;
            } else if (TedeeBindingConstants.C_CONNECTED_LOCK.equals(channelId)) {
                connectedLockState = state;
            }
        }

        @Override
        protected void updateStatus(ThingStatus status, ThingStatusDetail detail) {
        }

        @Override
        protected void updateStatus(ThingStatus status) {
        }

        @Override
        protected void updateStatus(ThingStatusDetail detail, @Nullable String description) {
            lastDetail = detail;
        }

        @Override
        protected void updateProperty(String name, @Nullable String value) {
        }
    }
}
