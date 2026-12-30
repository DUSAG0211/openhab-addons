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
import org.openhab.binding.tedee.internal.TedeeBindingConstants;
import org.openhab.binding.tedee.internal.api.TedeeDoorSensor;
import org.openhab.binding.tedee.internal.configuration.TedeeDoorSensorConfiguration;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;

/**
 * Updates state channels for a Tedee Cloud door sensor. Tedee reports whether the door is open through the paired
 * lock, not through the sensor.
 *
 * @author Alexander Goll - Initial contribution
 */
@NonNullByDefault
public class TedeeDoorSensorHandler extends TedeeCloudAccessoryHandler<TedeeDoorSensor> {

    public TedeeDoorSensorHandler(Thing thing) {
        super(thing, "@text/status.door-sensor.id-required", "@text/status.door-sensor.not-found");
    }

    @Override
    protected int configuredAccessoryId() {
        return getConfigAs(TedeeDoorSensorConfiguration.class).doorSensorId;
    }

    @Override
    protected void publishAccessoryState(TedeeDoorSensor doorSensor) {
        updateProperty(TedeeBindingConstants.PROPERTY_NAME, doorSensor.name);
        updateProperty(TedeeBindingConstants.PROPERTY_SERIAL_NUMBER, doorSensor.serialNumber);
        updateProperty(TedeeBindingConstants.PROPERTY_FIRMWARE_VERSION, doorSensor.firmwareVersion);
        updateStatus(ThingStatus.ONLINE);
    }
}
