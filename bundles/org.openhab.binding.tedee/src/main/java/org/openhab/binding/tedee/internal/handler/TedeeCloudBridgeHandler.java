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

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.http.HttpStatus;
import org.openhab.binding.tedee.internal.api.TedeeApiException;
import org.openhab.binding.tedee.internal.api.TedeeCloudAccessory;
import org.openhab.binding.tedee.internal.api.TedeeCloudApi;
import org.openhab.binding.tedee.internal.api.TedeeDoorSensor;
import org.openhab.binding.tedee.internal.api.TedeeKeypad;
import org.openhab.binding.tedee.internal.api.TedeeLock;
import org.openhab.binding.tedee.internal.configuration.TedeeCloudConfiguration;
import org.openhab.binding.tedee.internal.discovery.TedeeCloudDiscoveryService;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseBridgeHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.types.Command;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/**
 * Handles the Tedee Cloud bridge, including API communication, connection
 * monitoring, and access to Tedee lock operations for child Things.
 *
 * @author Alex Goll - Initial contribution
 * @author Alexander Goll - Keypad state and PIN creation support
 * @author Alexander Goll - Door sensor state support
 */
@NonNullByDefault
public class TedeeCloudBridgeHandler extends BaseBridgeHandler implements TedeeTransportProvider {

    private static final long DEVICE_REFRESH_DELAY_MILLIS = 500;

    private final HttpClient client;
    private final Logger logger = LoggerFactory.getLogger(TedeeCloudBridgeHandler.class);

    private volatile @Nullable TedeeCloudApi api;
    private @Nullable ScheduledFuture<?> job;
    private TedeeCloudConfiguration cfg = new TedeeCloudConfiguration();
    private final Map<Integer, TedeeKeypadHandler> registeredKeypads = new ConcurrentHashMap<>();
    private final Map<Integer, TedeeDoorSensorHandler> registeredDoorSensors = new ConcurrentHashMap<>();
    private volatile boolean disposed;
    private final AtomicBoolean deviceRefreshQueued = new AtomicBoolean();
    private volatile @Nullable ScheduledFuture<?> deviceRefreshJob;
    private final Object refreshLock = new Object();
    private boolean refreshRunning;
    private boolean refreshRequested;

    @FunctionalInterface
    private interface AccessoryLoader<A extends TedeeCloudAccessory> {
        List<A> load(TedeeCloudApi api) throws TedeeApiException;
    }

    /**
     * Creates a handler for the Tedee Cloud bridge.
     *
     * @param bridge the Tedee Cloud bridge Thing
     * @param client the HTTP client used for API communication
     */
    public TedeeCloudBridgeHandler(Bridge bridge, HttpClient client) {
        super(bridge);
        this.client = client;
    }

    /**
     * Returns the handler services provided by this bridge.
     *
     * @return the collection of supported handler service classes
     */
    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return List.of(TedeeCloudDiscoveryService.class);
    }

    /**
     * Initializes the cloud bridge, validates its configuration, creates the
     * API client, and schedules periodic connectivity checks.
     */
    @Override
    public void initialize() {
        disposed = false;
        deviceRefreshQueued.set(false);
        cfg = getConfigAs(TedeeCloudConfiguration.class);

        if (cfg.personalAccessKey.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/status.cloud-bridge.access-key-required");
            return;
        }

        api = new TedeeCloudApi(client, cfg.personalAccessKey);
        registerChildAccessories();

        scheduler.execute(this::runRefresh);

        job = scheduler.scheduleWithFixedDelay(this::runRefresh, cfg.pollInterval, cfg.pollInterval, TimeUnit.SECONDS);
    }

    private TedeeCloudApi apiOrThrow() {
        TedeeCloudApi currentApi = api;
        if (currentApi == null) {
            throw new IllegalStateException("Tedee Cloud API is not initialized");
        }
        return currentApi;
    }

    /**
     * Retrieves information about a Tedee lock through the cloud API.
     *
     * @param id the identifier of the lock
     * @return the lock information
     * @throws TedeeApiException if the API request fails
     */
    @Override
    public TedeeLock getLock(int id) throws TedeeApiException {
        return apiOrThrow().getLock(id);
    }

    /**
     * Retrieves the Tedee locks accessible through the cloud account.
     *
     * @return the list of accessible locks
     * @throws TedeeApiException if the API request fails
     */
    @Override
    public List<TedeeLock> getLocks() throws TedeeApiException {
        return apiOrThrow().getLocks();
    }

    /**
     * Retrieves the keypads assigned to the cloud account.
     *
     * @return the keypads
     * @throws TedeeApiException if the API request fails
     */
    public List<TedeeKeypad> getKeypads() throws TedeeApiException {
        return apiOrThrow().getKeypads();
    }

    /**
     * Retrieves the door sensors assigned to the cloud account.
     *
     * @return the door sensors
     * @throws TedeeApiException if the API request fails
     */
    public List<TedeeDoorSensor> getDoorSensors() throws TedeeApiException {
        return apiOrThrow().getDoorSensors();
    }

    /**
     * Sends a command to lock the specified Tedee lock.
     *
     * @param id the identifier of the lock
     * @throws TedeeApiException if the API request fails
     */
    @Override
    public void lock(int id) throws TedeeApiException {
        apiOrThrow().lock(id);
    }

    /**
     * Sends a command to unlock the specified Tedee lock.
     *
     * @param id the identifier of the lock
     * @throws TedeeApiException if the API request fails
     */
    @Override
    public void unlock(int id) throws TedeeApiException {
        apiOrThrow().unlock(id);
    }

    /**
     * Sends a command to unlock the specified Tedee lock without pulling the
     * latch.
     *
     * @param id the identifier of the lock
     * @throws TedeeApiException if the API request fails
     */
    @Override
    public void unlockWithoutPull(int id) throws TedeeApiException {
        apiOrThrow().unlockWithoutPull(id);
    }

    /**
     * Sends a command to pull the latch of the specified Tedee lock.
     *
     * @param id the identifier of the lock
     * @throws TedeeApiException if the API request fails
     */
    @Override
    public void pull(int id) throws TedeeApiException {
        apiOrThrow().pull(id);
    }

    /**
     * Sends a command to unlock the specified Tedee lock or pull the latch,
     * according to the supported device operation.
     *
     * @param id the identifier of the lock
     * @throws TedeeApiException if the API request fails
     */
    @Override
    public void unlockOrPull(int id) throws TedeeApiException {
        apiOrThrow().unlockOrPull(id);
    }

    /**
     * Creates a PIN on the specified Tedee lock.
     *
     * @param id the identifier of the lock
     * @param pin the PIN creation request, already checked against the API rules
     * @throws TedeeApiException if the API request fails
     */
    @Override
    public void createPin(int id, JsonObject pin) throws TedeeApiException {
        apiOrThrow().createPin(id, pin);
    }

    /**
     * Indicates whether the cloud bridge is initialized and online.
     *
     * @return {@code true} if the API client is initialized and the bridge is online;
     *         {@code false} otherwise
     */
    @Override
    public boolean ready() {
        return api != null && getThing().getStatus() == ThingStatus.ONLINE;
    }

    /**
     * Runs a refresh unless one is already running, in which case that refresh runs once more after it finished.
     *
     * <p>
     * Refreshes are serialized so that the response of an older refresh cannot overwrite the lock, keypad or
     * bridge state already published by a newer one. No lock is held while the cloud requests are made.
     */
    private void runRefresh() {
        synchronized (refreshLock) {
            if (refreshRunning) {
                refreshRequested = true;
                return;
            }
            refreshRunning = true;
        }

        boolean finished = false;
        try {
            while (true) {
                check();
                synchronized (refreshLock) {
                    if (disposed || !refreshRequested) {
                        refreshRequested = false;
                        refreshRunning = false;
                        finished = true;
                        return;
                    }
                    refreshRequested = false;
                }
            }
        } finally {
            if (!finished) {
                synchronized (refreshLock) {
                    refreshRequested = false;
                    refreshRunning = false;
                }
            }
        }
    }

    private void check() {
        TedeeCloudApi currentApi = api;

        if (disposed || currentApi == null) {
            return;
        }

        try {
            List<TedeeLock> locks = currentApi.getLocks();
            if (!isCurrentApi(currentApi)) {
                return;
            }
            updateStatus(ThingStatus.ONLINE);
            refreshAccessories(currentApi, locks);
        } catch (TedeeApiException e) {
            if (!isCurrentApi(currentApi)) {
                return;
            }
            logger.warn("Tedee Cloud check failed: {}", e.getMessage());

            ThingStatusDetail detail = e.getStatus() == HttpStatus.UNAUTHORIZED_401
                    || e.getStatus() == HttpStatus.FORBIDDEN_403 ? ThingStatusDetail.CONFIGURATION_ERROR
                            : ThingStatusDetail.COMMUNICATION_ERROR;

            updateStatus(detail, localizedStatusDescription("status.api-communication-error", e.getMessage()));
        } catch (RuntimeException e) {
            logger.error("Unexpected error while checking Tedee Cloud", e);

            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR,
                    localizedStatusDescription("status.cloud-bridge.unexpected-error", e.getMessage()));
        }
    }

    private static String localizedStatusDescription(String key, @Nullable String detail) {
        if (detail == null || detail.isBlank()) {
            return "@text/status.unknown-error";
        }

        JsonArray arguments = new JsonArray();
        arguments.add(detail);
        return "@text/" + key + " " + arguments;
    }

    /**
     * Handles commands received by the cloud bridge.
     *
     * <p>
     * The bridge does not currently expose command channels, so commands
     * received here are not processed.
     *
     * @param channel the channel on which the command was received
     * @param command the command to handle
     */
    @Override
    public void handleCommand(ChannelUID channel, Command command) {
    }

    /**
     * Cancels the scheduled connectivity check and releases the API client
     * reference when the bridge handler is disposed.
     */
    @Override
    public void dispose() {
        disposed = true;
        ScheduledFuture<?> currentJob = job;
        if (currentJob != null) {
            currentJob.cancel(true);
        }
        ScheduledFuture<?> currentRefreshJob = deviceRefreshJob;
        if (currentRefreshJob != null) {
            currentRefreshJob.cancel(false);
            deviceRefreshJob = null;
        }
        deviceRefreshQueued.set(false);

        api = null;
        registeredKeypads.clear();
        registeredDoorSensors.clear();
        super.dispose();
    }

    /**
     * Registers the handlers of accessories that are already initialized. When the bridge configuration changes, the
     * framework disposes and initializes this handler again while its child handlers stay initialized, so they do
     * not register themselves again.
     */
    private void registerChildAccessories() {
        for (Thing child : getThing().getThings()) {
            if (child.getHandler() instanceof TedeeCloudAccessoryHandler<?> accessoryHandler) {
                if (accessoryHandler.getAccessoryId() > 0) {
                    accessoryHandler.registerWith(this);
                }
            }
        }
    }

    /**
     * Registers an accessory handler to receive the accessory state of every refresh. Ignored after the bridge was
     * disposed.
     *
     * @param handler the handler of the keypad or door sensor Thing
     * @param accessoryId the Tedee ID of the accessory
     */
    void registerAccessoryHandler(TedeeCloudAccessoryHandler<?> handler, int accessoryId) {
        if (disposed) {
            return;
        }
        switch (handler) {
            case TedeeKeypadHandler keypad -> registeredKeypads.put(accessoryId, keypad);
            case TedeeDoorSensorHandler doorSensor -> registeredDoorSensors.put(accessoryId, doorSensor);
            default -> throw new IllegalArgumentException("Unsupported Tedee accessory handler " + handler);
        }
    }

    /**
     * Unregisters an accessory handler, unless another handler has been registered for the accessory since.
     *
     * @param handler the handler of the keypad or door sensor Thing
     * @param accessoryId the Tedee ID of the accessory
     */
    void unregisterAccessoryHandler(TedeeCloudAccessoryHandler<?> handler, int accessoryId) {
        registeredKeypads.remove(accessoryId, handler);
        registeredDoorSensors.remove(accessoryId, handler);
    }

    /**
     * Requests a refresh of the registered keypads and door sensors.
     *
     * <p>
     * Every accessory initialization and every channel REFRESH command calls this method, so at startup it is called
     * many times in quick succession. Requests that arrive while a refresh is still queued are merged into that
     * refresh, so each burst causes a single set of cloud requests.
     */
    void refreshDevices() {
        if (disposed || !deviceRefreshQueued.compareAndSet(false, true)) {
            return;
        }
        deviceRefreshJob = scheduler.schedule(this::runDeviceRefresh, DEVICE_REFRESH_DELAY_MILLIS,
                TimeUnit.MILLISECONDS);
    }

    private void runDeviceRefresh() {
        // Cleared before the refresh so that a request arriving during this refresh queues another one.
        deviceRefreshQueued.set(false);
        if (!disposed && (!registeredKeypads.isEmpty() || !registeredDoorSensors.isEmpty())) {
            runRefresh();
        }
    }

    private void refreshAccessories(TedeeCloudApi currentApi, List<TedeeLock> locks) {
        Map<Integer, String> lockNames = new HashMap<>();
        for (TedeeLock lock : locks) {
            lockNames.put(lock.id, lock.name);
        }
        // The keypad endpoint is not paged and getDoorSensors() reads every page, so an accessory missing from a
        // successful response is no longer assigned to the account.
        refreshAccessories(currentApi, registeredKeypads, TedeeCloudApi::getKeypads, lockNames, "keypad");
        refreshAccessories(currentApi, registeredDoorSensors, TedeeCloudApi::getDoorSensors, lockNames, "door sensor");
    }

    private <A extends TedeeCloudAccessory> void refreshAccessories(TedeeCloudApi currentApi,
            Map<Integer, ? extends TedeeCloudAccessoryHandler<A>> registered, AccessoryLoader<A> loader,
            Map<Integer, String> lockNames, String accessoryName) {
        if (!isCurrentApi(currentApi) || registered.isEmpty()) {
            return;
        }
        // Handlers registered during the request are updated by the refresh their registration requested.
        Map<Integer, ? extends TedeeCloudAccessoryHandler<A>> handlers = Map.copyOf(registered);
        try {
            Map<Integer, A> accessoriesById = new HashMap<>();
            for (A accessory : loader.load(currentApi)) {
                accessoriesById.put(accessory.id, accessory);
            }
            for (Map.Entry<Integer, ? extends TedeeCloudAccessoryHandler<A>> entry : handlers.entrySet()) {
                if (!isCurrentApi(currentApi)) {
                    return;
                }
                @Nullable
                A accessory = accessoriesById.get(entry.getKey());
                if (accessory == null) {
                    entry.getValue().updateAccessoryMissing(entry.getKey());
                } else {
                    Integer lockId = accessory.connectedToLockId;
                    entry.getValue().updateAccessoryData(accessory, lockId == null ? null : lockNames.get(lockId));
                }
            }
        } catch (TedeeApiException e) {
            logger.debug("Tedee Cloud {} refresh failed: {}", accessoryName, e.getMessage());
        } catch (RuntimeException e) {
            logger.error("Unexpected error during Tedee Cloud {} refresh", accessoryName, e);
        }
    }

    private boolean isCurrentApi(TedeeCloudApi currentApi) {
        return !disposed && Objects.equals(api, currentApi);
    }
}
