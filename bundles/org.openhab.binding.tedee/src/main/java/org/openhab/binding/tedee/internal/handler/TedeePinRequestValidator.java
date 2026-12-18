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

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

import org.eclipse.jdt.annotation.NonNullByDefault;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Checks a PIN creation request against the rules of the Tedee API that will receive it, so that an invalid request
 * is reported with a clear reason instead of being rejected by the API.
 *
 * <p>
 * The two APIs use different formats for the access window:
 * <ul>
 * <li>Cloud API v37: dates and daily times are ISO-8601 date-time strings, the alias must not be empty, and the PIN
 * must contain at least three different digits and must not be a strictly ascending or descending sequence.</li>
 * <li>Local Bridge API 1.19: dates are Unix timestamps in seconds, daily times are seconds from midnight
 * (0-86399), {@code 0} or an omitted value means unbounded, and the alias may be empty but is limited to 32 bytes
 * UTF-8.</li>
 * </ul>
 *
 * <p>
 * The reasons of {@link InvalidPinRequestException} are shown on the {@code pin-result} channel and therefore never
 * contain request values.
 *
 * @author Alexander Goll - Initial contribution
 */
@NonNullByDefault
final class TedeePinRequestValidator {

    static final String PIN = "pin";
    static final String ALIAS = "alias";
    static final String START_DATE = "startDate";
    static final String END_DATE = "endDate";
    static final String DAY_START_TIME = "dayStartTime";
    static final String DAY_END_TIME = "dayEndTime";
    static final String WEEKDAYS = "weekDays";

    private static final int LOCAL_ALIAS_MAX_BYTES = 32;
    private static final long LOCAL_MAX_TIMESTAMP = Integer.MAX_VALUE;
    private static final long LOCAL_MAX_DAY_TIME = 86_399;

    private TedeePinRequestValidator() {
    }

    /**
     * Checks a request that will be sent to the Tedee Cloud API.
     *
     * @param request the PIN creation request
     * @throws InvalidPinRequestException if the request does not meet the Cloud API rules
     */
    static void checkCloudRequest(JsonObject request) {
        String pin = checkPin(request);
        if (pin.chars().distinct().count() < 3) {
            throw new InvalidPinRequestException(TedeePinMessage.PIN_DISTINCT_DIGITS);
        }
        if (isSequence(pin, 1) || isSequence(pin, -1)) {
            throw new InvalidPinRequestException(TedeePinMessage.PIN_SEQUENCE);
        }
        if (checkAlias(request).isEmpty()) {
            throw new InvalidPinRequestException(TedeePinMessage.ALIAS_REQUIRED);
        }
        for (String field : new String[] { START_DATE, END_DATE, DAY_START_TIME, DAY_END_TIME }) {
            checkCloudDateTime(request, field);
        }
    }

    /**
     * Checks a request that will be sent to the local Tedee Bridge API.
     *
     * @param request the PIN creation request
     * @throws InvalidPinRequestException if the request does not meet the Bridge API rules
     */
    static void checkLocalRequest(JsonObject request) {
        checkPin(request);
        if (checkAlias(request).getBytes(StandardCharsets.UTF_8).length > LOCAL_ALIAS_MAX_BYTES) {
            throw new InvalidPinRequestException(TedeePinMessage.ALIAS_LENGTH, Integer.toString(LOCAL_ALIAS_MAX_BYTES));
        }
        long startDate = localNumber(request, START_DATE, LOCAL_MAX_TIMESTAMP);
        long endDate = localNumber(request, END_DATE, LOCAL_MAX_TIMESTAMP);
        if (startDate != 0 && endDate != 0 && endDate <= startDate) {
            throw new InvalidPinRequestException(TedeePinMessage.END_DATE_ORDER);
        }
        long dayStartTime = localNumber(request, DAY_START_TIME, LOCAL_MAX_DAY_TIME);
        long dayEndTime = localNumber(request, DAY_END_TIME, LOCAL_MAX_DAY_TIME);
        if (dayStartTime != 0 && dayEndTime != 0 && dayEndTime < dayStartTime) {
            throw new InvalidPinRequestException(TedeePinMessage.DAY_TIME_ORDER);
        }
    }

    private static String checkPin(JsonObject request) {
        JsonElement value = request.get(PIN);
        if (value == null || !value.isJsonPrimitive() || !value.getAsString().matches("[0-9]{5,8}")) {
            throw new InvalidPinRequestException(TedeePinMessage.PIN_LENGTH);
        }
        return value.getAsString();
    }

    private static String checkAlias(JsonObject request) {
        JsonElement value = request.get(ALIAS);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new InvalidPinRequestException(TedeePinMessage.ALIAS_TEXT);
        }
        return value.getAsString();
    }

    private static boolean isSequence(String pin, int step) {
        for (int i = 1; i < pin.length(); i++) {
            if (pin.charAt(i) - pin.charAt(i - 1) != step) {
                return false;
            }
        }
        return true;
    }

    private static void checkCloudDateTime(JsonObject request, String field) {
        JsonElement value = request.get(field);
        if (value == null || value.isJsonNull()) {
            return;
        }
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
            try {
                DateTimeFormatter.ISO_DATE_TIME.parse(value.getAsString());
                return;
            } catch (DateTimeParseException e) {
                // reported below
            }
        }
        throw new InvalidPinRequestException(TedeePinMessage.CLOUD_DATE_TIME, field);
    }

    private static long localNumber(JsonObject request, String field, long max) {
        JsonElement value = request.get(field);
        if (value == null || value.isJsonNull()) {
            return 0;
        }
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
            BigDecimal number = value.getAsBigDecimal();
            if (number.signum() >= 0 && number.compareTo(BigDecimal.valueOf(max)) <= 0
                    && number.stripTrailingZeros().scale() <= 0) {
                return number.longValue();
            }
        }
        throw new InvalidPinRequestException(TedeePinMessage.LOCAL_NUMBER, field, Long.toString(max));
    }

    /**
     * Signals a PIN request that does not meet the rules of the receiving API. The message is safe to show to the
     * user.
     */
    static final class InvalidPinRequestException extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;

        InvalidPinRequestException(TedeePinMessage reason, String... arguments) {
            super(reason.format((Object[]) arguments));
        }
    }
}
