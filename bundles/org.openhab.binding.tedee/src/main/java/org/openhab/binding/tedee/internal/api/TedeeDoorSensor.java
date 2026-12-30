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
package org.openhab.binding.tedee.internal.api;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Cloud state returned for a Tedee door sensor.
 *
 * @author Alexander Goll - Initial contribution
 */
@NonNullByDefault
public class TedeeDoorSensor extends TedeeCloudAccessory {
    public String firmwareVersion = "";
}
