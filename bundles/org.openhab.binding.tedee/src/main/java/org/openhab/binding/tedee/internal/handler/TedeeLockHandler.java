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

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.http.HttpStatus;
import org.openhab.binding.tedee.internal.TedeeBindingConstants;
import org.openhab.binding.tedee.internal.api.TedeeApiException;
import org.openhab.binding.tedee.internal.api.TedeeLock;
import org.openhab.binding.tedee.internal.configuration.TedeeLockConfiguration;
import org.openhab.binding.tedee.internal.handler.TedeePinRequestValidator.InvalidPinRequestException;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Handles a Tedee lock Thing, including polling its status, processing commands,
 * and applying updates received through webhooks.
 *
 * @author Alex Goll - Initial contribution
 * @author Alexander Goll - PIN creation command support
 */
@NonNullByDefault
public class TedeeLockHandler extends BaseThingHandler {
    private static final String PIN_ACTION_FIELD = "action";
    private static final String PIN_CREATE_ACTION = "CREATE";
    private static final Set<String> PIN_REQUEST_FIELDS = Set.of(TedeePinRequestValidator.PIN,
            TedeePinRequestValidator.ALIAS, TedeePinRequestValidator.START_DATE, TedeePinRequestValidator.END_DATE,
            TedeePinRequestValidator.DAY_START_TIME, TedeePinRequestValidator.DAY_END_TIME,
            TedeePinRequestValidator.WEEKDAYS);
    private static final List<String> PIN_ACCESS_WINDOW_FIELDS = List.of(TedeePinRequestValidator.START_DATE,
            TedeePinRequestValidator.END_DATE, TedeePinRequestValidator.DAY_START_TIME,
            TedeePinRequestValidator.DAY_END_TIME);
    /** PIN input channels whose value is echoed as channel state, mapped to their PIN request field. */
    private static final Map<String, String> PIN_INPUT_FIELDS = Map.of(TedeeBindingConstants.C_PIN_ALIAS,
            TedeePinRequestValidator.ALIAS, TedeeBindingConstants.C_PIN_START_DATE, TedeePinRequestValidator.START_DATE,
            TedeeBindingConstants.C_PIN_END_DATE, TedeePinRequestValidator.END_DATE,
            TedeeBindingConstants.C_PIN_DAY_START_TIME, TedeePinRequestValidator.DAY_START_TIME,
            TedeeBindingConstants.C_PIN_DAY_END_TIME, TedeePinRequestValidator.DAY_END_TIME,
            TedeeBindingConstants.C_PIN_WEEKDAYS, TedeePinRequestValidator.WEEKDAYS);

    private volatile TedeeLockConfiguration cfg = new TedeeLockConfiguration();
    private @Nullable ScheduledFuture<?> job;
    private final Logger logger = LoggerFactory.getLogger(TedeeLockHandler.class);
    private final Set<ScheduledFuture<?>> pendingCommands = new HashSet<>();

    private long commandGeneration;
    private boolean disposed;
    private volatile @Nullable String pin;
    private final Map<String, String> pinInputs = new ConcurrentHashMap<>();

    /**
     * Creates a handler for a Tedee lock.
     *
     * @param t the Tedee lock Thing
     */
    public TedeeLockHandler(Thing t) {
        super(t);
    }

    /**
     * Initializes the handler, validates the lock configuration, and schedules
     * periodic status polling.
     */
    @Override
    public void initialize() {
        ScheduledFuture<?> currentJob = job;
        if (currentJob != null) {
            currentJob.cancel(true);
            job = null;
        }

        final long generation;
        synchronized (pendingCommands) {
            disposed = false;
            commandGeneration++;
            generation = commandGeneration;
            pendingCommands.forEach(future -> future.cancel(false));
            pendingCommands.clear();
        }

        cfg = getConfigAs(TedeeLockConfiguration.class);
        if (cfg.deviceId <= 0) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/status.lock.device-id-required");
            return;
        }

        int n = Math.max(2, cfg.pollInterval);

        logger.info("Starting polling for Tedee lock {} every {} seconds", cfg.deviceId, n);

        job = scheduler.scheduleWithFixedDelay(() -> refresh(generation), 0, n, TimeUnit.SECONDS);
    }

    /**
     * Handles commands received on the Tedee lock's channels.
     *
     * A refresh command schedules a status update. Lock and action commands
     * are forwarded to the bridge handler when the transport is available.
     *
     * @param c the channel on which the command was received
     * @param x the command to handle
     */
    @Override
    public void handleCommand(ChannelUID c, Command x) {
        final int deviceId = cfg.deviceId;

        if (x instanceof RefreshType) {
            logger.debug("Refresh requested for Tedee lock {}", deviceId);
            scheduleRefresh(0);
            return;
        }

        if (c.getId().startsWith("pin")) {
            logger.debug("PIN command received on channel '{}' for Tedee lock {}", c.getId(), deviceId);
        } else {
            logger.debug("Command '{}' received on channel '{}' for Tedee lock {}", x, c.getId(), deviceId);
        }

        TedeeTransportProvider provider = transportProvider();
        if (provider == null || !provider.ready()) {
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE, "@text/status.lock.transport-offline");
            return;
        }

        if (TedeeBindingConstants.C_LOCK.equals(c.getId()) && x instanceof OnOffType) {
            queueAction(provider, deviceId, x == OnOffType.ON ? "LOCK" : "UNLOCK");
        } else if (TedeeBindingConstants.C_ACTION.equals(c.getId()) && x instanceof StringType) {
            queueAction(provider, deviceId, x.toString().toUpperCase(Locale.ROOT));
        } else if (x instanceof StringType stringCommand) {
            String channelId = c.getId();
            String pinField = PIN_INPUT_FIELDS.get(channelId);
            if (TedeeBindingConstants.C_PIN.equals(channelId)) {
                pin = stringCommand.toString();
            } else if (pinField != null) {
                pinInputs.put(pinField, stringCommand.toString());
                updateState(channelId, stringCommand);
            } else if (TedeeBindingConstants.C_PIN_COMMAND.equals(channelId)) {
                queuePinCreate(provider, deviceId, stringCommand.toString());
            }
        }
    }

    private void queuePinCreate(TedeeTransportProvider provider, int deviceId, String command) {
        JsonObject request;
        try {
            request = command.trim().startsWith("{")
                    ? allowedPinRequest(JsonParser.parseString(command).getAsJsonObject())
                    : createPinRequest();
            if (provider instanceof TedeeCloudBridgeHandler) {
                TedeePinRequestValidator.checkCloudRequest(request);
            } else {
                TedeePinRequestValidator.checkLocalRequest(request);
            }
        } catch (InvalidPinRequestException e) {
            updateState(TedeeBindingConstants.C_PIN_RESULT,
                    pinResult(TedeePinMessage.INVALID_REQUEST_REASON, e.getMessage()));
            return;
        } catch (RuntimeException e) {
            // Other parser messages may quote the command, which contains the PIN.
            updateState(TedeeBindingConstants.C_PIN_RESULT, pinResult(TedeePinMessage.INVALID_REQUEST));
            return;
        } finally {
            // A PIN input is consumed by one creation attempt so a later CREATE cannot silently reuse it.
            pin = null;
        }

        synchronized (pendingCommands) {
            if (!disposed) {
                long generation = commandGeneration;
                schedulePending(() -> runQueuedPinCreate(provider, deviceId, request, generation), 0);
            }
        }
    }

    private void runQueuedPinCreate(TedeeTransportProvider provider, int deviceId, JsonObject request,
            long generation) {
        if (!isCurrentGeneration(generation) || !provider.ready()) {
            return;
        }

        try {
            provider.createPin(deviceId, request);
            updatePinResult(generation, pinResult(TedeePinMessage.CREATED));
        } catch (TedeeApiException e) {
            updatePinResult(generation, pinResult(TedeePinMessage.API_ERROR, String.valueOf(e.getMessage())));
        }
    }

    private void updateSwitch(String channelId, @Nullable Integer value) {
        if (value != null) {
            updateState(channelId, OnOffType.from(value.intValue() != 0));
        }
    }

    private void updateNumber(String channelId, @Nullable Integer value) {
        if (value != null) {
            updateState(channelId, new DecimalType(value.intValue()));
        }
    }

    private static StringType pinResult(TedeePinMessage message, Object... arguments) {
        return new StringType(message.format(arguments));
    }

    private boolean isCurrentGeneration(long generation) {
        synchronized (pendingCommands) {
            return !disposed && generation == commandGeneration;
        }
    }

    private void updatePinResult(long generation, StringType result) {
        synchronized (pendingCommands) {
            if (!disposed && generation == commandGeneration) {
                updateState(TedeeBindingConstants.C_PIN_RESULT, result);
            }
        }
    }

    private void clearPinInputs() {
        pin = null;
        pinInputs.clear();
    }

    private JsonObject createPinRequest() {
        JsonObject request = new JsonObject();
        String currentPin = pin;
        if (currentPin != null) {
            request.addProperty(TedeePinRequestValidator.PIN, currentPin);
        }
        request.addProperty(TedeePinRequestValidator.ALIAS, pinInputs.getOrDefault(TedeePinRequestValidator.ALIAS, ""));
        for (String field : PIN_ACCESS_WINDOW_FIELDS) {
            addIfPresent(request, field, pinInputs.get(field));
        }
        String weekdays = pinInputs.get(TedeePinRequestValidator.WEEKDAYS);
        if (weekdays != null && !weekdays.isBlank()) {
            request.addProperty(TedeePinRequestValidator.WEEKDAYS, weekdaysMask(weekdays));
        }
        return request;
    }

    private static void addIfPresent(JsonObject request, String name, @Nullable String value) {
        if (value != null && !value.isBlank()) {
            if (value.matches("-?[0-9]+")) {
                request.addProperty(name, Long.parseLong(value));
            } else {
                request.addProperty(name, value);
            }
        }
    }

    private static JsonObject allowedPinRequest(JsonObject source) {
        JsonObject request = new JsonObject();
        for (Map.Entry<String, JsonElement> entry : source.entrySet()) {
            String name = entry.getKey();
            JsonElement value = entry.getValue();
            if (PIN_ACTION_FIELD.equals(name)) {
                if (!value.isJsonPrimitive() || !PIN_CREATE_ACTION.equalsIgnoreCase(value.getAsString())) {
                    throw new InvalidPinRequestException(TedeePinMessage.ACTION_UNSUPPORTED);
                }
            } else if (TedeePinRequestValidator.WEEKDAYS.equals(name) && !value.isJsonNull()) {
                if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
                    throw new InvalidPinRequestException(TedeePinMessage.WEEKDAYS_FORMAT);
                }
                request.addProperty(name, weekdaysMask(value.getAsString()));
            } else if (PIN_REQUEST_FIELDS.contains(name) && (value.isJsonPrimitive() || value.isJsonNull())) {
                request.add(name, value);
            } else {
                throw new InvalidPinRequestException(TedeePinMessage.UNSUPPORTED_FIELD, name);
            }
        }
        if (!request.has(TedeePinRequestValidator.ALIAS)) {
            request.addProperty(TedeePinRequestValidator.ALIAS, "");
        }
        return request;
    }

    /**
     * Converts a comma-separated list of day numbers such as {@code 1,2,5}, where {@code 1} is Monday and
     * {@code 7} is Sunday, into the weekday bitmask expected by the Tedee API (Monday is bit 0).
     *
     * @param days the comma-separated day numbers
     * @return the weekday bitmask
     * @throws InvalidPinRequestException if an entry is not a day number from 1 to 7
     */
    static int weekdaysMask(String days) {
        int mask = 0;
        for (String entry : days.split(",")) {
            String day = entry.trim();
            if (!day.matches("[1-7]")) {
                throw new InvalidPinRequestException(TedeePinMessage.WEEKDAYS_FORMAT);
            }
            mask |= 1 << (Integer.parseInt(day) - 1);
        }
        return mask;
    }

    /**
     * Executes a lock action through the associated bridge's transport provider.
     *
     * @param provider the provider used to communicate with the lock
     * @param deviceId the identifier of the Tedee lock
     * @param action the action to execute
     * @throws TedeeApiException if the API request fails
     */
    void executeAction(TedeeTransportProvider provider, int deviceId, String action) throws TedeeApiException {
        switch (action) {
            case "LOCK" -> provider.lock(deviceId);
            case "UNLOCK" -> provider.unlock(deviceId);
            case "UNLOCK_NO_PULL" -> provider.unlockWithoutPull(deviceId);
            case "UNLOCK_OR_PULL" -> provider.unlockOrPull(deviceId);
            case "PULL" -> provider.pull(deviceId);
            default -> logger.warn("Unsupported Tedee action '{}'", action);
        }
    }

    private void refresh(long generation) {
        final int deviceId;
        synchronized (pendingCommands) {
            if (disposed || generation != commandGeneration) {
                return;
            }
            deviceId = cfg.deviceId;
        }
        logger.info("Polling Tedee lock {}", deviceId);

        TedeeTransportProvider provider = transportProvider();
        if (provider == null || !provider.ready()) {
            synchronized (pendingCommands) {
                if (!disposed && generation == commandGeneration) {
                    updateStatus(ThingStatusDetail.BRIDGE_OFFLINE, "@text/status.lock.transport-offline");
                }
            }
            return;
        }

        try {
            TedeeLock l = provider.getLock(deviceId);
            synchronized (pendingCommands) {
                if (disposed || generation != commandGeneration) {
                    logger.debug("Ignoring stale refresh result for Tedee lock {}", deviceId);
                    return;
                }
                if (l.id != deviceId) {
                    logger.warn("Ignoring refresh response for Tedee lock {} while polling lock {}", l.id, deviceId);
                    return;
                }

                logger.debug(
                        "Tedee lock {} status: state={}, doorState={}, battery={}%, charging={}, jammed={}, connected={}, firmware='{}'",
                        deviceId, l.state, l.doorState, l.batteryLevel, l.isCharging, l.jammed, l.isConnected,
                        l.version);

                if (l.state == 6) {
                    updateState(TedeeBindingConstants.C_LOCK, OnOffType.ON);
                } else if (l.state == 2) {
                    updateState(TedeeBindingConstants.C_LOCK, OnOffType.OFF);
                }

                updateState(TedeeBindingConstants.C_STATE, new StringType(state(l.state)));

                Integer doorState = l.doorState;
                if (doorState != null) {
                    updateState(TedeeBindingConstants.C_DOOR, new StringType(door(doorState.intValue())));
                }
                updateNumber(TedeeBindingConstants.C_BATTERY, l.batteryLevel);
                updateSwitch(TedeeBindingConstants.C_CHARGING, l.isCharging);
                updateSwitch(TedeeBindingConstants.C_JAMMED, l.jammed);
                updateSwitch(TedeeBindingConstants.C_CONNECTED, l.isConnected);

                TedeeLock.DeviceSettings settings = l.deviceSettings;
                if (settings != null) {
                    updateSwitch(TedeeBindingConstants.C_AUTO_LOCK_ENABLED, settings.autoLockEnabled);
                    updateNumber(TedeeBindingConstants.C_AUTO_LOCK_DELAY, settings.autoLockDelay);
                    updateSwitch(TedeeBindingConstants.C_AUTO_LOCK_IMPLICIT_ENABLED, settings.autoLockImplicitEnabled);
                    updateNumber(TedeeBindingConstants.C_AUTO_LOCK_IMPLICIT_DELAY, settings.autoLockImplicitDelay);
                    updateSwitch(TedeeBindingConstants.C_PULL_SPRING_ENABLED, settings.pullSpringEnabled);
                    updateNumber(TedeeBindingConstants.C_PULL_SPRING_DURATION, settings.pullSpringDuration);
                    updateSwitch(TedeeBindingConstants.C_AUTO_PULL_SPRING_ENABLED, settings.autoPullSpringEnabled);
                    updateSwitch(TedeeBindingConstants.C_POSTPONED_LOCK_ENABLED, settings.postponedLockEnabled);
                    updateNumber(TedeeBindingConstants.C_POSTPONED_LOCK_DELAY, settings.postponedLockDelay);
                    updateSwitch(TedeeBindingConstants.C_BUTTON_LOCK_ENABLED, settings.buttonLockEnabled);
                    updateSwitch(TedeeBindingConstants.C_BUTTON_UNLOCK_ENABLED, settings.buttonUnlockEnabled);
                }

                updateProperty(TedeeBindingConstants.PROPERTY_NAME, l.name);
                updateProperty(TedeeBindingConstants.PROPERTY_SERIAL_NUMBER, l.serialNumber);
                updateProperty(TedeeBindingConstants.PROPERTY_DEVICE_TYPE, "" + l.type);
                updateProperty(TedeeBindingConstants.PROPERTY_FIRMWARE_VERSION, l.version);

                updateStatus(ThingStatus.ONLINE);
            }
        } catch (TedeeApiException e) {
            logger.warn("Polling failed for Tedee lock {}: {}", deviceId, e.getMessage());
            synchronized (pendingCommands) {
                if (!disposed && generation == commandGeneration) {
                    updateStatus(ThingStatusDetail.COMMUNICATION_ERROR,
                            localizedStatusDescription("status.lock.polling-error", e.getMessage()));
                }
            }
        } catch (RuntimeException e) {
            logger.error("Unexpected error while polling Tedee lock {}", deviceId, e);
        }
    }

    /**
     * Applies a webhook update containing the lock state, door state, and jammed status.
     *
     * @param state the lock state reported by Tedee
     * @param doorState the door state reported by Tedee
     * @param jammed the jammed status reported by Tedee, where zero means not jammed
     */
    void handleWebhook(int state, int doorState, int jammed) {
        logger.debug("Applying Tedee webhook to lock {}: state={}, doorState={}, jammed={}", cfg.deviceId, state,
                doorState, jammed);

        if (state == 6) {
            updateState(TedeeBindingConstants.C_LOCK, OnOffType.ON);
        } else if (state == 2) {
            updateState(TedeeBindingConstants.C_LOCK, OnOffType.OFF);
        }

        updateState(TedeeBindingConstants.C_STATE, new StringType(state(state)));
        updateState(TedeeBindingConstants.C_DOOR, new StringType(door(doorState)));
        updateState(TedeeBindingConstants.C_JAMMED, OnOffType.from(jammed != 0));

        if (isTransientState(state)) {
            scheduleRefresh(3);
        }

        updateStatus(ThingStatus.ONLINE);
    }

    /**
     * Applies a webhook update for the lock's bridge connectivity.
     *
     * @param isConnected the connection status reported by Tedee, where zero means disconnected
     */
    void handleConnectionWebhook(int isConnected) {
        logger.debug("Applying Tedee connection webhook to lock {}: isConnected={}", cfg.deviceId, isConnected);

        updateState(TedeeBindingConstants.C_CONNECTED, OnOffType.from(isConnected != 0));
        updateStatus(ThingStatus.ONLINE);
    }

    /**
     * Applies a webhook update for the lock's battery level.
     *
     * @param batteryLevel the battery level reported by Tedee, as a percentage
     */
    void handleBatteryWebhook(int batteryLevel) {
        logger.debug("Applying Tedee battery webhook to lock {}: batteryLevel={}", cfg.deviceId, batteryLevel);

        updateState(TedeeBindingConstants.C_BATTERY, new DecimalType(batteryLevel));
        updateStatus(ThingStatus.ONLINE);
    }

    /**
     * Applies a webhook update for the lock's charging status.
     *
     * @param charging whether the lock is charging
     */
    void handleChargingWebhook(boolean charging) {
        logger.debug("Applying Tedee charging webhook to lock {}: charging={}", cfg.deviceId, charging);

        updateState(TedeeBindingConstants.C_CHARGING, OnOffType.from(charging));
        updateStatus(ThingStatus.ONLINE);
    }

    /**
     * Schedules a refresh after a webhook reported changed lock settings, so the new settings are read from the lock.
     */
    void handleSettingsWebhook() {
        logger.debug("Scheduling Tedee lock refresh after settings webhook for lock {}", cfg.deviceId);
        scheduleRefresh(0);
    }

    private @Nullable TedeeTransportProvider transportProvider() {
        Bridge b = getBridge();

        if (b == null) {
            return null;
        }

        return b.getHandler() instanceof TedeeTransportProvider provider ? provider : null;
    }

    private static String state(int s) {
        return switch (s) {
            case 0 -> "UNCALIBRATED";
            case 1 -> "CALIBRATION";
            case 2 -> "OPEN";
            case 3 -> "PARTIALLY_OPEN";
            case 4 -> "OPENING";
            case 5 -> "CLOSING";
            case 6 -> "CLOSED";
            case 7 -> "PULL_SPRING";
            case 8 -> "PULLING";
            case 9 -> "UNKNOWN";
            case 255 -> "UNPULLING";
            default -> "UNKNOWN";
        };
    }

    private static boolean isTransientState(int state) {
        return switch (state) {
            case 4, 5, 7, 8, 255 -> true;
            default -> false;
        };
    }

    private static String door(int s) {
        return switch (s) {
            case 0 -> "NOT_PAIRED";
            case 1 -> "UNKNOWN"; // Disconnected
            case 2 -> "OPEN";
            case 3 -> "CLOSED";
            default -> "UNKNOWN";
        };
    }

    /**
     * Queues a lock action while binding the action to the current device configuration.
     *
     * @param provider transport provider to use for the action
     * @param deviceId device ID captured when the command was accepted
     * @param action Tedee action to execute
     */
    private void queueAction(TedeeTransportProvider provider, int deviceId, String action) {
        synchronized (pendingCommands) {
            if (disposed) {
                logger.debug("Ignoring Tedee action '{}' because the lock handler is disposed", action);
                return;
            }

            final long generation = commandGeneration;
            schedulePending(() -> runQueuedAction(provider, deviceId, action, generation), 0);
        }
    }

    private void scheduleRefresh(long delaySeconds) {
        synchronized (pendingCommands) {
            if (!disposed) {
                scheduleRefresh(delaySeconds, commandGeneration);
            }
        }
    }

    private void scheduleRefresh(long delaySeconds, long generation) {
        if (!disposed && generation == commandGeneration) {
            schedulePending(() -> runScheduledRefresh(generation), delaySeconds);
        }
    }

    private void runScheduledRefresh(long generation) {
        try {
            synchronized (pendingCommands) {
                if (disposed || generation != commandGeneration) {
                    return;
                }
            }
            refresh(generation);
        } finally {
            synchronized (pendingCommands) {
                pendingCommands.removeIf(ScheduledFuture::isDone);
            }
        }
    }

    private void schedulePending(Runnable task, long delaySeconds) {
        pendingCommands.removeIf(ScheduledFuture::isDone);
        pendingCommands.add(scheduler.schedule(task, delaySeconds, TimeUnit.SECONDS));
    }

    private void runQueuedAction(TedeeTransportProvider provider, int deviceId, String action, long generation) {
        try {
            synchronized (pendingCommands) {
                if (disposed || generation != commandGeneration) {
                    logger.debug("Ignoring stale Tedee action '{}' for lock {}", action, deviceId);
                    return;
                }
            }

            if (!provider.ready()) {
                logger.debug("Ignoring Tedee action '{}' because the transport is offline", action);
                return;
            }

            synchronized (pendingCommands) {
                if (disposed || generation != commandGeneration) {
                    logger.debug("Ignoring stale Tedee action '{}' for lock {}", action, deviceId);
                    return;
                }
            }

            logger.debug("Sending Tedee action '{}' to lock {}", action, deviceId);

            executeAction(provider, deviceId, action);

            logger.debug("Tedee action '{}' accepted for lock {}", action, deviceId);

            synchronized (pendingCommands) {
                if (!disposed && generation == commandGeneration) {
                    scheduleRefresh(1, generation);
                    scheduleRefresh(3, generation);
                    scheduleRefresh(5, generation);
                    scheduleRefresh(10, generation);
                }
            }
        } catch (TedeeApiException e) {
            logger.warn("Tedee action '{}' failed for lock {}: {}", action, deviceId, e.getMessage());
            updateStatus(
                    e.getStatus() == HttpStatus.UNAUTHORIZED_401 || e.getStatus() == HttpStatus.FORBIDDEN_403
                            ? ThingStatusDetail.CONFIGURATION_ERROR
                            : ThingStatusDetail.COMMUNICATION_ERROR,
                    localizedStatusDescription("status.lock.action-error", e.getMessage()));
        } catch (IllegalStateException e) {
            logger.warn("Tedee transport unavailable for lock {}: {}", deviceId, e.getMessage());
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE,
                    localizedStatusDescription("status.lock.transport-unavailable", e.getMessage()));
        } finally {
            synchronized (pendingCommands) {
                pendingCommands.removeIf(ScheduledFuture::isDone);
            }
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
     * Stops scheduled polling and releases the resources associated with this handler.
     */
    @Override
    public void dispose() {
        ScheduledFuture<?> currentJob = job;
        if (currentJob != null) {
            currentJob.cancel(true);
            job = null;
        }

        synchronized (pendingCommands) {
            disposed = true;
            commandGeneration++;
            pendingCommands.forEach(future -> future.cancel(false));
            pendingCommands.clear();
        }

        clearPinInputs();
        super.dispose();
    }
}
