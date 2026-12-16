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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.tedee.internal.TedeeBindingConstants;
import org.openhab.binding.tedee.internal.api.TedeeDoorSensor;
import org.openhab.binding.tedee.internal.configuration.TedeeDoorSensorConfiguration;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.UnDefType;

/**
 * Updates state channels for a Tedee Cloud door sensor.
 *
 * <p>
 * Tedee reports the actual open/closed state through the paired lock. This
 * handler therefore exposes the sensor battery and pairing information only.
 *
 * @author Alexander Goll - Initial contribution
 */
@NonNullByDefault
public class TedeeDoorSensorHandler extends BaseThingHandler {
    private int doorSensorId;
    private volatile boolean disposed;

    public TedeeDoorSensorHandler(Thing thing) {
        super(thing);
    }

    @Override
    public void initialize() {
        disposed = false;
        doorSensorId = getConfigAs(TedeeDoorSensorConfiguration.class).doorSensorId;
        if (doorSensorId <= 0) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "Door sensor ID is required");
            return;
        }

        TedeeCloudBridgeHandler bridgeHandler = getBridgeHandler();
        if (bridgeHandler == null) {
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
            return;
        }

        bridgeHandler.registerDoorSensorHandler(doorSensorId, this);
        updateStatus(ThingStatus.UNKNOWN);
        bridgeHandler.refreshDevices();
    }

    @Override
    public void dispose() {
        disposed = true;
        TedeeCloudBridgeHandler bridgeHandler = getBridgeHandler();
        if (bridgeHandler != null) {
            bridgeHandler.unregisterDoorSensorHandler(doorSensorId, this);
        }
        super.dispose();
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (command instanceof RefreshType) {
            TedeeCloudBridgeHandler bridgeHandler = getBridgeHandler();
            if (bridgeHandler != null) {
                bridgeHandler.refreshDevices();
            }
        }
    }

    void updateDoorSensorData(TedeeDoorSensor sensor, @Nullable String connectedLockName) {
        if (disposed) {
            return;
        }

        Integer batteryLevel = sensor.batteryLevel;
        updateState(TedeeBindingConstants.C_BATTERY,
                batteryLevel == null ? UnDefType.UNDEF : new DecimalType(batteryLevel.intValue()));
        updateState(TedeeBindingConstants.C_DOOR_SENSOR_CONNECTED_LOCK,
                connectedLockName == null ? UnDefType.UNDEF : new StringType(connectedLockName));

        updateProperty("name", sensor.name);
        updateProperty("serialNumber", sensor.serialNumber);
        updateProperty("deviceType", Integer.toString(sensor.type));
        updateProperty("firmwareVersion", sensor.softwareVersion);
        updateStatus(ThingStatus.ONLINE);
    }

    /**
     * Marks the door sensor as gone after a complete door sensor list from the cloud did not contain it.
     */
    void updateDoorSensorMissing() {
        if (disposed) {
            return;
        }
        updateStatus(ThingStatusDetail.GONE, "@text/status.door-sensor.not-found");
    }

    int getDoorSensorId() {
        return doorSensorId;
    }

    private @Nullable TedeeCloudBridgeHandler getBridgeHandler() {
        Bridge bridge = getBridge();
        return bridge != null && bridge.getHandler() instanceof TedeeCloudBridgeHandler handler ? handler : null;
    }
}
