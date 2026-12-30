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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.binding.tedee.internal.TedeeBindingConstants;
import org.openhab.binding.tedee.internal.api.TedeeDoorSensor;
import org.openhab.binding.tedee.internal.configuration.TedeeDoorSensorConfiguration;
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

    private static final int DOOR_SENSOR_ID = 456;

    private final TestableTedeeDoorSensorHandler handler = new TestableTedeeDoorSensorHandler();

    @Test
    void shouldPublishStateAndClearUnknownValues() {
        TedeeDoorSensor sensor = doorSensor(DOOR_SENSOR_ID);

        handler.updateAccessoryData(sensor, "Front door");

        assertEquals(new DecimalType(91), handler.states.get(TedeeBindingConstants.C_BATTERY));
        assertEquals(new StringType("Front door"), handler.states.get(TedeeBindingConstants.C_CONNECTED_LOCK));
        assertEquals(ThingStatus.ONLINE, handler.lastStatus);

        sensor.batteryLevel = null;
        handler.updateAccessoryData(sensor, null);

        assertEquals(UnDefType.UNDEF, handler.states.get(TedeeBindingConstants.C_BATTERY));
        assertEquals(UnDefType.UNDEF, handler.states.get(TedeeBindingConstants.C_CONNECTED_LOCK));
    }

    @Test
    void shouldIgnoreStateOfOtherSensorAndAfterDispose() {
        handler.updateAccessoryData(doorSensor(DOOR_SENSOR_ID + 1), "Front door");
        handler.updateAccessoryMissing(DOOR_SENSOR_ID + 1);
        assertEquals(ThingStatusDetail.BRIDGE_OFFLINE, handler.lastDetail);

        handler.updateAccessoryMissing(DOOR_SENSOR_ID);
        assertEquals(ThingStatusDetail.GONE, handler.lastDetail);

        handler.dispose();
        handler.updateAccessoryData(doorSensor(DOOR_SENSOR_ID), "Front door");
        assertEquals(Map.of(), handler.states);
    }

    @Test
    void shouldNotBeDisposedWhilePublishing() throws InterruptedException {
        Thread disposer = new Thread(handler::dispose);
        disposer.setDaemon(true);
        handler.disposer = disposer;

        handler.updateAccessoryData(doorSensor(DOOR_SENSOR_ID), "Front door");

        assertFalse(handler.disposedWhilePublishing);
        disposer.join(5000);
        assertFalse(disposer.isAlive());
    }

    private static TedeeDoorSensor doorSensor(int id) {
        TedeeDoorSensor sensor = new TedeeDoorSensor();
        sensor.id = id;
        sensor.batteryLevel = 91;
        return sensor;
    }

    private static final class TestableTedeeDoorSensorHandler extends TedeeDoorSensorHandler {
        private final Map<String, State> states = new ConcurrentHashMap<>();
        private @Nullable ThingStatus lastStatus;
        private @Nullable ThingStatusDetail lastDetail;
        private @Nullable Thread disposer;
        private boolean disposedWhilePublishing;

        TestableTedeeDoorSensorHandler() {
            super(mock(Thing.class));
            initialize();
        }

        @Override
        protected <T> T getConfigAs(Class<T> configurationClass) {
            TedeeDoorSensorConfiguration configuration = new TedeeDoorSensorConfiguration();
            configuration.doorSensorId = DOOR_SENSOR_ID;
            return configurationClass.cast(configuration);
        }

        @Override
        protected void updateState(String channelId, State state) {
            Thread currentDisposer = disposer;
            if (currentDisposer != null) {
                disposer = null;
                currentDisposer.start();
                try {
                    // Without the lock, dispose() finishes here, before the state is published.
                    currentDisposer.join(500);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                disposedWhilePublishing = !currentDisposer.isAlive();
            }
            states.put(channelId, state);
        }

        @Override
        protected void updateProperty(String name, @Nullable String value) {
        }

        @Override
        protected void updateStatus(ThingStatusDetail detail, @Nullable String description) {
            lastDetail = detail;
        }

        @Override
        protected void updateStatus(ThingStatus status, ThingStatusDetail detail) {
        }

        @Override
        protected void updateStatus(ThingStatus status) {
            lastStatus = status;
        }
    }
}
