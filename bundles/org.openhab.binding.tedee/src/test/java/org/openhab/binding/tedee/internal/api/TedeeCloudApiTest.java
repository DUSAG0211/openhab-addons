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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.junit.jupiter.api.Test;

import com.google.gson.JsonObject;

/**
 * Tests the Tedee Cloud API client.
 *
 * @author Alex Goll - Initial contribution
 */
class TedeeCloudApiTest {

    private static final int DEVICE_ID = 12345;
    private static final int REQUEST_TIMEOUT_SECONDS = 10;

    private final HttpClient client = mock(HttpClient.class);
    private final Request request = mock(Request.class, RETURNS_SELF);
    private final ContentResponse response = mock(ContentResponse.class);
    private final TedeeCloudApi api = new TedeeCloudApi(client, "personal-key");

    @Test
    void getLockUsesRequestTimeoutAndParsesResponse()
            throws TedeeApiException, InterruptedException, ExecutionException, TimeoutException {
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(200);
        when(response.getContentAsString()).thenReturn("""
                {
                  "result": {
                    "id": 12345,
                    "name": "Front door",
                    "serialNumber": "ABC123",
                    "deviceState": {
                      "state": 2,
                      "batteryLevel": 87
                    }
                  }
                }
                """);

        TedeeLock lock = api.getLock(DEVICE_ID);

        assertEquals(DEVICE_ID, lock.id);
        assertEquals("Front door", lock.name);
        assertEquals(87, lock.batteryLevel);
        verify(client).newRequest("https://api.tedee.com/api/v37/my/lock/12345");
        verify(request).timeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    @Test
    void unlockUsesRequestTimeoutAndSendsCommand()
            throws TedeeApiException, InterruptedException, ExecutionException, TimeoutException {
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(204);

        api.unlock(DEVICE_ID);

        verify(client).newRequest("https://api.tedee.com/api/v37/my/lock/12345/operation/unlock");
        verify(request).timeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    @Test
    void getKeypadsKeepsUnknownConnectionStateAndBatteryLevel()
            throws TedeeApiException, InterruptedException, ExecutionException, TimeoutException {
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(200);
        when(response.getContentAsString()).thenReturn(
                "{\"result\":[{\"id\":456,\"connectedToLockId\":123,\"deviceState\":{\"batteryLevel\":null}}]}");

        List<TedeeKeypad> keypads = api.getKeypads();

        assertEquals(1, keypads.size());
        assertEquals(456, keypads.get(0).id);
        assertNull(keypads.get(0).isConnected);
        assertNull(keypads.get(0).batteryLevel);
        assertEquals(123, keypads.get(0).connectedToLockId);
    }

    @Test
    void getKeypadsReportsMalformedKeypadDataAsApiException()
            throws InterruptedException, ExecutionException, TimeoutException {
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(200);
        when(response.getContentAsString()).thenReturn("{\"result\":[{\"id\":456,\"isConnected\":{}}]}");

        assertThrows(TedeeApiException.class, api::getKeypads);
    }

    @Test
    void getDoorSensorsReportsMalformedDoorSensorDataAsApiException()
            throws InterruptedException, ExecutionException, TimeoutException {
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(200);
        when(response.getContentAsString())
                .thenReturn("{\"result\":{\"doorSensors\":[{\"id\":456,\"type\":\"sensor\"}]}}");

        assertThrows(TedeeApiException.class, api::getDoorSensors);
    }

    @Test
    void getLocksStopsWhenEveryPageIsFull() throws InterruptedException, ExecutionException, TimeoutException {
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(200);
        String fullPage = IntStream.rangeClosed(1, 100).mapToObj(id -> "{\"id\":" + id + "}")
                .collect(Collectors.joining(",", "{\"result\":[", "]}"));
        when(response.getContentAsString()).thenReturn(fullPage);

        assertThrows(TedeeApiException.class, api::getLocks);
        verify(client, times(100)).newRequest(anyString());
    }

    @Test
    void createPinUsesCloudPinEndpoint()
            throws TedeeApiException, InterruptedException, ExecutionException, TimeoutException {
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(201);

        JsonObject pin = new JsonObject();
        pin.addProperty("pin", "827364");
        api.createPin(DEVICE_ID, pin);

        verify(client).newRequest("https://api.tedee.com/api/v37/my/lock/12345/pin");
    }

    @Test
    void getDoorSensorsUsesCloudDoorSensorEndpoint()
            throws TedeeApiException, InterruptedException, ExecutionException, TimeoutException {
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(200);
        when(response.getContentAsString()).thenReturn("""
                {
                  "result": {
                    "page": 1,
                    "itemsPerPage": 100,
                    "doorSensors": [{
                      "id": 67890,
                      "name": "Front door sensor",
                      "serialNumber": "SENSOR123",
                      "type": 8,
                      "connectedToLockId": 12345,
                      "softwareVersions": [{"version": "1.2.3"}],
                      "deviceState": {"batteryLevel": 91}
                    }]
                  }
                }
                """);

        var doorSensors = api.getDoorSensors();

        assertEquals(1, doorSensors.size());
        TedeeDoorSensor doorSensor = doorSensors.get(0);
        assertEquals(67890, doorSensor.id);
        assertEquals("Front door sensor", doorSensor.name);
        assertEquals("SENSOR123", doorSensor.serialNumber);
        assertEquals(12345, doorSensor.connectedToLockId);
        assertEquals(91, doorSensor.batteryLevel);
        assertEquals("1.2.3", doorSensor.softwareVersion);
        verify(client).newRequest("https://api.tedee.com/api/v37/my/doorsensor?ItemsPerPage=100&Page=1");
        verify(request).timeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
