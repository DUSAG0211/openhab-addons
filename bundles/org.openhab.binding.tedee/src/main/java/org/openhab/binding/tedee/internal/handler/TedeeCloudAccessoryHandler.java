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
 * Base handler for Tedee Cloud accessories that pair with a lock.
 *
 * <p>
 * The cloud bridge polls the accessories and pushes their state to the registered handlers, so this handler only
 * registers itself with the bridge and publishes the state it receives.
 *
 * @param <A> the accessory type reported by the cloud
 * @author Alexander Goll - Initial contribution
 */
@NonNullByDefault
public abstract class TedeeCloudAccessoryHandler<A extends TedeeCloudAccessory> extends BaseThingHandler {
    private final String idRequiredText;
    private final String notFoundText;
    private volatile int accessoryId;
    private volatile boolean disposed;
    private volatile @Nullable TedeeCloudBridgeHandler registeredBridge;

    /**
     * @param thing the accessory Thing
     * @param idRequiredText the status description used when the accessory ID is not configured
     * @param notFoundText the status description used when the cloud no longer reports the accessory
     */
    protected TedeeCloudAccessoryHandler(Thing thing, String idRequiredText, String notFoundText) {
        super(thing);
        this.idRequiredText = idRequiredText;
        this.notFoundText = notFoundText;
    }

    /**
     * @return the accessory ID from the Thing configuration
     */
    protected abstract int configuredAccessoryId();

    /**
     * Publishes accessory specific channels and the Thing status. Battery, connected lock and properties are
     * published by {@link #updateAccessoryData}.
     *
     * @param accessory the accessory state
     */
    protected abstract void publishAccessoryState(A accessory);

    /**
     * Validates the accessory ID, registers with the cloud bridge and requests a refresh.
     */
    @Override
    public void initialize() {
        disposed = false;
        accessoryId = configuredAccessoryId();
        if (accessoryId <= 0) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, idRequiredText);
            return;
        }
        TedeeCloudBridgeHandler bridgeHandler = getBridgeHandler();
        if (bridgeHandler == null) {
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
            return;
        }
        registerWith(bridgeHandler);
        updateStatus(ThingStatus.UNKNOWN);
        bridgeHandler.refreshDevices();
    }

    /**
     * Unregisters from the cloud bridge. State that arrives afterwards is ignored.
     */
    @Override
    public void dispose() {
        disposed = true;
        // The bridge registered with rather than the current one: the Bridge may already be removed or replaced.
        TedeeCloudBridgeHandler bridgeHandler = registeredBridge;
        registeredBridge = null;
        if (bridgeHandler != null) {
            bridgeHandler.unregisterAccessoryHandler(this, accessoryId);
        }
        super.dispose();
    }

    /**
     * Requests a refresh from the cloud bridge on {@link RefreshType#REFRESH}; all channels are read-only.
     *
     * @param channelUID the channel that received the command
     * @param command the command
     */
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
     * @return the configured accessory ID, or a value {@code <= 0} if the handler is not initialized with a valid ID
     */
    int getAccessoryId() {
        return accessoryId;
    }

    /**
     * Registers this handler with the bridge so that it receives the accessory state of every refresh.
     *
     * @param bridgeHandler the cloud bridge handler
     */
    void registerWith(TedeeCloudBridgeHandler bridgeHandler) {
        registeredBridge = bridgeHandler;
        bridgeHandler.registerAccessoryHandler(this, getAccessoryId());
    }

    /**
     * Publishes the state reported by the cloud.
     *
     * @param accessory the accessory state
     * @param connectedLockName the name of the paired lock, or {@code null} if unknown or not paired
     */
    void updateAccessoryData(A accessory, @Nullable String connectedLockName) {
        if (!isCurrent(accessory.id)) {
            return;
        }
        // The cloud reports no battery level once the last reading is older than 30 days.
        Integer batteryLevel = accessory.batteryLevel;
        updateState(TedeeBindingConstants.C_BATTERY,
                batteryLevel == null ? UnDefType.UNDEF : new DecimalType(batteryLevel.intValue()));
        updateState(TedeeBindingConstants.C_CONNECTED_LOCK,
                connectedLockName == null ? UnDefType.UNDEF : new StringType(connectedLockName));
        updateProperty(TedeeBindingConstants.PROPERTY_NAME, accessory.name);
        updateProperty(TedeeBindingConstants.PROPERTY_SERIAL_NUMBER, accessory.serialNumber);
        updateProperty(TedeeBindingConstants.PROPERTY_DEVICE_TYPE, Integer.toString(accessory.type));
        updateProperty(TedeeBindingConstants.PROPERTY_FIRMWARE_VERSION, accessory.softwareVersion);
        publishAccessoryState(accessory);
    }

    /**
     * Marks the accessory as gone after a complete accessory list from the cloud did not contain it.
     *
     * @param id the accessory ID that was looked up
     */
    void updateAccessoryMissing(int id) {
        if (!isCurrent(id)) {
            return;
        }
        updateStatus(ThingStatusDetail.GONE, notFoundText);
    }

    /**
     * A configuration change initializes this same handler again, possibly with another ID, while a refresh started
     * before may still deliver state for the previous ID.
     */
    private boolean isCurrent(int id) {
        return !disposed && id == accessoryId;
    }

    private @Nullable TedeeCloudBridgeHandler getBridgeHandler() {
        Bridge bridge = getBridge();
        return bridge != null && bridge.getHandler() instanceof TedeeCloudBridgeHandler handler ? handler : null;
    }
}
