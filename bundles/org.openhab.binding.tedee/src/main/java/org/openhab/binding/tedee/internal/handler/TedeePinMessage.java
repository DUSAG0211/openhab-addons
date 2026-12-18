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

import java.text.MessageFormat;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Texts shown on the {@code pin-result} channel. They are intentionally not translated, so rules can rely on them.
 *
 * <p>
 * Arguments never contain request values, so the PIN cannot appear in a result.
 *
 * @author Alexander Goll - Initial contribution
 */
@NonNullByDefault
enum TedeePinMessage {
    CREATED("CREATED"),
    API_ERROR("ERROR: {0}"),
    INVALID_REQUEST("ERROR: invalid PIN request"),
    INVALID_REQUEST_REASON("ERROR: invalid PIN request: {0}"),
    PIN_LENGTH("the PIN must contain 5 to 8 digits"),
    PIN_DISTINCT_DIGITS("the PIN must contain at least 3 different digits"),
    PIN_SEQUENCE("the PIN must not be an ascending or descending sequence"),
    ALIAS_REQUIRED("an alias is required by the Tedee Cloud API"),
    ALIAS_TEXT("the alias must be text"),
    ALIAS_LENGTH("the alias must not be longer than {0} bytes"),
    CLOUD_DATE_TIME("{0} must be an ISO-8601 date-time for the Tedee Cloud API"),
    LOCAL_NUMBER("{0} must be a whole number from 0 to {1} for the Tedee Bridge API"),
    END_DATE_ORDER("endDate must be after startDate"),
    DAY_TIME_ORDER("dayEndTime must not be before dayStartTime"),
    ACTION_UNSUPPORTED("only the CREATE action is supported"),
    WEEKDAYS_FORMAT("weekDays must be a list of day numbers from 1 to 7"),
    UNSUPPORTED_FIELD("unsupported field {0}");

    private final String text;

    TedeePinMessage(String text) {
        this.text = text;
    }

    /**
     * Formats the text. Numeric arguments should be passed as strings, as {@link MessageFormat} would otherwise add
     * grouping separators.
     */
    String format(Object... arguments) {
        return MessageFormat.format(text, arguments);
    }
}
