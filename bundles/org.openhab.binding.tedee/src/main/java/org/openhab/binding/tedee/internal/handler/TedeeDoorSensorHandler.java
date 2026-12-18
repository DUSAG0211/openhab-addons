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
import org.openhab.binding.tedee.internal.api.TedeeDoorSensor;
import org.openhab.binding.tedee.internal.configuration.TedeeDoorSensorConfiguration;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;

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
public class TedeeDoorSensorHandler extends TedeeCloudAccessoryHandler<TedeeDoorSensor> {

    /**
     * Creates a handler for a Tedee door sensor.
     *
     * @param thing the door sensor Thing
     */
    public TedeeDoorSensorHandler(Thing thing) {
        super(thing, "@text/status.door-sensor.id-required", "@text/status.door-sensor.not-found");
    }

    @Override
    protected int configuredAccessoryId() {
        return getConfigAs(TedeeDoorSensorConfiguration.class).doorSensorId;
    }

    @Override
    protected void register(TedeeCloudBridgeHandler bridgeHandler, int id) {
        bridgeHandler.registerDoorSensorHandler(id, this);
    }

    @Override
    protected void unregister(TedeeCloudBridgeHandler bridgeHandler, int id) {
        bridgeHandler.unregisterDoorSensorHandler(id, this);
    }

    @Override
    protected void publishAccessoryState(TedeeDoorSensor doorSensor) {
        updateStatus(ThingStatus.ONLINE);
    }
}
