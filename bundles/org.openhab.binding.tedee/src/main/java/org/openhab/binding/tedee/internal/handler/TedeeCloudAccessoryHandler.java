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
import org.openhab.binding.tedee.internal.api.TedeeCloudAccessory;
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
 * Base handler for Tedee Cloud accessories that are paired with a lock. The cloud bridge polls the accessories and
 * passes their state to the registered handlers.
 *
 * @param <A> the accessory type
 * @author Alexander Goll - Initial contribution
 */
@NonNullByDefault
public abstract class TedeeCloudAccessoryHandler<A extends TedeeCloudAccessory> extends BaseThingHandler {
    private final String idRequiredText;
    private final String notFoundText;
    /** Makes checking that state is still wanted and publishing it one step. No request is made while holding it. */
    private final Object lifecycleLock = new Object();
    private volatile int accessoryId;
    private boolean disposed;

    /**
     * @param thing the accessory Thing
     * @param idRequiredText the status description for a missing accessory ID
     * @param notFoundText the status description for an accessory that the cloud no longer reports
     */
    protected TedeeCloudAccessoryHandler(Thing thing, String idRequiredText, String notFoundText) {
        super(thing);
        this.idRequiredText = idRequiredText;
        this.notFoundText = notFoundText;
    }

    /**
     * Returns the accessory ID from the Thing configuration.
     */
    protected abstract int configuredAccessoryId();

    /**
     * Publishes the state that is specific to the accessory type, and the Thing status.
     */
    protected abstract void publishAccessoryState(A accessory);

    @Override
    public void initialize() {
        int id = configuredAccessoryId();
        TedeeCloudBridgeHandler bridgeHandler = getBridgeHandler();
        synchronized (lifecycleLock) {
            disposed = false;
            accessoryId = id;
            if (id <= 0) {
                updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, idRequiredText);
                return;
            }
            if (bridgeHandler == null) {
                updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
                return;
            }
            updateStatus(ThingStatus.UNKNOWN);
        }
        bridgeHandler.registerAccessoryHandler(id, this);
        bridgeHandler.refreshDevices();
    }

    @Override
    public void dispose() {
        synchronized (lifecycleLock) {
            disposed = true;
        }
        TedeeCloudBridgeHandler bridgeHandler = getBridgeHandler();
        if (bridgeHandler != null) {
            bridgeHandler.unregisterAccessoryHandler(accessoryId, this);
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

    /**
     * Publishes the state reported by the cloud.
     *
     * @param accessory the accessory state
     * @param connectedLockName the name of the paired lock, or {@code null} if unknown or not paired
     */
    void updateAccessoryData(A accessory, @Nullable String connectedLockName) {
        synchronized (lifecycleLock) {
            if (!isCurrent(accessory.id)) {
                return;
            }
            // The cloud reports no battery level once the last reading is older than 30 days.
            Integer batteryLevel = accessory.batteryLevel;
            updateState(TedeeBindingConstants.C_BATTERY,
                    batteryLevel == null ? UnDefType.UNDEF : new DecimalType(batteryLevel.intValue()));
            updateState(TedeeBindingConstants.C_CONNECTED_LOCK,
                    connectedLockName == null ? UnDefType.UNDEF : new StringType(connectedLockName));
            publishAccessoryState(accessory);
        }
    }

    /**
     * Marks the accessory as gone after a complete list from the cloud did not contain it.
     *
     * @param id the accessory ID that was looked up
     */
    void updateAccessoryMissing(int id) {
        synchronized (lifecycleLock) {
            if (isCurrent(id)) {
                updateStatus(ThingStatusDetail.GONE, notFoundText);
            }
        }
    }

    /**
     * A configuration change initializes this same handler again, possibly with another ID, while a refresh
     * started before may still deliver the state of the previous accessory.
     */
    private boolean isCurrent(int id) {
        return !disposed && id == accessoryId;
    }

    int getAccessoryId() {
        return accessoryId;
    }

    private @Nullable TedeeCloudBridgeHandler getBridgeHandler() {
        Bridge bridge = getBridge();
        return bridge != null && bridge.getHandler() instanceof TedeeCloudBridgeHandler handler ? handler : null;
    }
}
