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
import org.openhab.binding.tedee.internal.api.TedeeKeypad;
import org.openhab.binding.tedee.internal.configuration.TedeeKeypadConfiguration;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.types.UnDefType;

/**
 * Updates state channels for a Tedee Cloud keypad.
 *
 * @author Alexander Goll - Initial contribution
 */
@NonNullByDefault
public class TedeeKeypadHandler extends TedeeCloudAccessoryHandler<TedeeKeypad> {

    /**
     * Creates a handler for a Tedee keypad.
     *
     * @param thing the keypad Thing
     */
    public TedeeKeypadHandler(Thing thing) {
        super(thing, "@text/status.keypad.id-required", "@text/status.keypad.not-found");
    }

    @Override
    protected int configuredAccessoryId() {
        return getConfigAs(TedeeKeypadConfiguration.class).keypadId;
    }

    @Override
    protected void register(TedeeCloudBridgeHandler bridgeHandler, int id) {
        bridgeHandler.registerKeypadHandler(id, this);
    }

    @Override
    protected void unregister(TedeeCloudBridgeHandler bridgeHandler, int id) {
        bridgeHandler.unregisterKeypadHandler(id, this);
    }

    @Override
    protected void publishAccessoryState(TedeeKeypad keypad) {
        Boolean connected = keypad.isConnected;
        updateState(TedeeBindingConstants.C_KEYPAD_CONNECTED,
                connected == null ? UnDefType.UNDEF : OnOffType.from(connected.booleanValue()));
        if (connected == null) {
            updateStatus(ThingStatus.UNKNOWN);
        } else if (connected) {
            updateStatus(ThingStatus.ONLINE);
        } else {
            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "@text/status.keypad.disconnected");
        }
    }
}
