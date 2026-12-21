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

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpStatus;
import org.junit.jupiter.api.Test;
import org.openhab.binding.tedee.internal.configuration.TedeeCloudConfiguration;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;

/**
 * Tests the connectivity separation between Tedee Cloud locks and their accessories.
 *
 * @author Alexander Goll - Initial contribution
 */
@NonNullByDefault
class TedeeCloudBridgeHandlerTest {

    private static final String LOCKS_URL = "https://api.tedee.com/api/v37/my/lock/?ItemsPerPage=100&Page=1";
    private static final String KEYPADS_URL = "https://api.tedee.com/api/v37/my/keypad";
    private static final String DOOR_SENSORS_URL = "https://api.tedee.com/api/v37/my/doorsensor?ItemsPerPage=100&Page=1";

    @Test
    void shouldNotRequestKeypadsWithoutRegisteredHandler() throws Exception {
        HttpClient client = mock(HttpClient.class);
        Request request = mock(Request.class, RETURNS_SELF);
        ContentResponse locksResponse = response(HttpStatus.OK_200,
                "{\"result\":[{\"id\":123,\"name\":\"Front door\"}]}");
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenReturn(locksResponse);

        TestableTedeeCloudBridgeHandler handler = handler(client);
        try {
            handler.initialize();

            assertTrue(handler.online.await(5, TimeUnit.SECONDS));
            handler.refreshDevices();
            verify(client).newRequest(LOCKS_URL);
            verify(client, never()).newRequest(KEYPADS_URL);
        } finally {
            handler.dispose();
        }
    }

    @Test
    void shouldRemainOnlineWhenKeypadRequestFails() throws Exception {
        HttpClient client = mock(HttpClient.class);
        Request request = mock(Request.class, RETURNS_SELF);
        ContentResponse locksResponse = response(HttpStatus.OK_200,
                "{\"result\":[{\"id\":123,\"name\":\"Front door\"}]}");
        ContentResponse keypadsResponse = response(HttpStatus.FORBIDDEN_403, "");
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenReturn(locksResponse, keypadsResponse);

        TestableTedeeCloudBridgeHandler handler = handler(client);
        handler.registerAccessoryHandler(mock(TedeeKeypadHandler.class), 456);
        try {
            handler.initialize();

            assertTrue(handler.online.await(5, TimeUnit.SECONDS));
            verify(client).newRequest(LOCKS_URL);
            // The keypad request is only sent after the bridge has gone online.
            verify(client, timeout(5000)).newRequest(KEYPADS_URL);
            assertTrue(handler.lastStatus == ThingStatus.ONLINE);
        } finally {
            handler.dispose();
        }
    }

    @Test
    void shouldRemainOnlineWhenDoorSensorRequestFails() throws Exception {
        HttpClient client = mock(HttpClient.class);
        Request request = mock(Request.class, RETURNS_SELF);
        ContentResponse locksResponse = response(HttpStatus.OK_200,
                "{\"result\":[{\"id\":123,\"name\":\"Front door\"}]}");
        ContentResponse doorSensorsResponse = response(HttpStatus.FORBIDDEN_403, "");
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenReturn(locksResponse, doorSensorsResponse);

        TestableTedeeCloudBridgeHandler handler = handler(client);
        handler.registerAccessoryHandler(mock(TedeeDoorSensorHandler.class), 456);
        try {
            handler.initialize();

            assertTrue(handler.online.await(5, TimeUnit.SECONDS));
            verify(client).newRequest(LOCKS_URL);
            verify(client, timeout(5000)).newRequest(DOOR_SENSORS_URL);
            assertTrue(handler.lastStatus == ThingStatus.ONLINE);
        } finally {
            handler.dispose();
        }
    }

    @Test
    void shouldIgnoreKeypadResponseFromPreviousApiSession() throws Exception {
        HttpClient client = mock(HttpClient.class);
        Request request = mock(Request.class, RETURNS_SELF);
        ContentResponse locksResponse = response(HttpStatus.OK_200,
                "{\"result\":[{\"id\":123,\"name\":\"Front door\"}]}");
        ContentResponse keypadsResponse = response(HttpStatus.OK_200,
                "{\"result\":[{\"id\":456,\"name\":\"Keypad\",\"isConnected\":true," + "\"connectedToLockId\":123}]}");
        ContentResponse newKeypadsResponse = response(HttpStatus.FORBIDDEN_403, "");
        CountDownLatch oldKeypadRequestStarted = new CountDownLatch(1);
        CountDownLatch releaseOldKeypadRequest = new CountDownLatch(1);
        CountDownLatch oldKeypadRequestFinished = new CountDownLatch(1);
        CountDownLatch newLockRequestStarted = new CountDownLatch(1);
        CountDownLatch releaseNewLockRequest = new CountDownLatch(1);
        AtomicInteger requestCount = new AtomicInteger();

        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenAnswer(invocation -> {
            return switch (requestCount.incrementAndGet()) {
                case 1 -> locksResponse;
                case 2 -> {
                    oldKeypadRequestStarted.countDown();
                    try {
                        releaseOldKeypadRequest.await(5, TimeUnit.SECONDS);
                    } finally {
                        oldKeypadRequestFinished.countDown();
                    }
                    yield keypadsResponse;
                }
                case 3 -> {
                    newLockRequestStarted.countDown();
                    releaseNewLockRequest.await(5, TimeUnit.SECONDS);
                    yield locksResponse;
                }
                case 4 -> newKeypadsResponse;
                default -> throw new IllegalStateException("Unexpected Tedee Cloud request");
            };
        });

        TestableTedeeCloudBridgeHandler handler = handler(client);
        handler.registerAccessoryHandler(mock(TedeeKeypadHandler.class), 456);
        try {
            handler.initialize();
            assertTrue(oldKeypadRequestStarted.await(5, TimeUnit.SECONDS));

            handler.dispose();
            handler.initialize();
            TedeeKeypadHandler replacementHandler = mock(TedeeKeypadHandler.class);
            handler.registerAccessoryHandler(replacementHandler, 456);

            // Refreshes are serialized, so the new session's refresh starts once the old one has finished.
            releaseOldKeypadRequest.countDown();
            assertTrue(oldKeypadRequestFinished.await(5, TimeUnit.SECONDS));
            assertTrue(newLockRequestStarted.await(5, TimeUnit.SECONDS));
            verify(replacementHandler, never()).updateAccessoryData(any(), any());

            releaseNewLockRequest.countDown();
        } finally {
            releaseOldKeypadRequest.countDown();
            releaseNewLockRequest.countDown();
            handler.dispose();
        }
    }

    @Test
    void shouldMarkRegisteredKeypadMissingFromResponseAsGone() throws Exception {
        HttpClient client = clientReturning("{\"result\":[{\"id\":456,\"isConnected\":true}]}");
        TedeeKeypadHandler presentKeypad = mock(TedeeKeypadHandler.class);
        TedeeKeypadHandler missingKeypad = mock(TedeeKeypadHandler.class);

        TestableTedeeCloudBridgeHandler handler = handler(client);
        handler.registerAccessoryHandler(presentKeypad, 456);
        handler.registerAccessoryHandler(missingKeypad, 789);
        try {
            handler.initialize();

            verify(presentKeypad, timeout(5000)).updateAccessoryData(any(), any());
            verify(missingKeypad, timeout(5000)).updateAccessoryMissing(anyInt());
            verify(presentKeypad, never()).updateAccessoryMissing(anyInt());
        } finally {
            handler.dispose();
        }
    }

    @Test
    void shouldMergeRefreshRequestsArrivingInQuickSuccession() throws Exception {
        HttpClient client = clientReturning("{\"result\":[{\"id\":456,\"isConnected\":true}]}");
        TedeeKeypadHandler keypad = mock(TedeeKeypadHandler.class);

        TestableTedeeCloudBridgeHandler handler = handler(client);
        handler.registerAccessoryHandler(keypad, 456);
        try {
            handler.initialize();
            verify(keypad, timeout(5000)).updateAccessoryData(any(), any());

            handler.refreshDevices();
            handler.refreshDevices();
            handler.refreshDevices();

            // One update from the initial check and one from the merged refresh; the bounded wait lets any
            // additional refresh run so that it would be counted.
            verify(keypad, timeout(5000).times(2)).updateAccessoryData(any(), any());
            verify(keypad, after(2000).times(2)).updateAccessoryData(any(), any());
        } finally {
            handler.dispose();
        }
    }

    @Test
    void shouldKeepPollingInitializedAccessoriesAfterBridgeReinitialization() throws Exception {
        HttpClient client = clientReturning("{\"result\":[{\"id\":456,\"isConnected\":true}]}");
        Request doorSensorsRequest = mock(Request.class, RETURNS_SELF);
        ContentResponse doorSensorsResponse = response(HttpStatus.OK_200,
                "{\"result\":{\"doorSensors\":[{\"id\":789,\"name\":\"Front door sensor\"}]}}");
        when(client.newRequest(DOOR_SENSORS_URL)).thenReturn(doorSensorsRequest);
        when(doorSensorsRequest.send()).thenReturn(doorSensorsResponse);
        TedeeKeypadHandler keypad = accessoryHandler(TedeeKeypadHandler.class, 456);
        TedeeDoorSensorHandler doorSensor = accessoryHandler(TedeeDoorSensorHandler.class, 789);
        List<Thing> children = List.of(childThing(keypad), childThing(doorSensor));
        Bridge bridge = mock(Bridge.class);
        when(bridge.getThings()).thenReturn(children);

        TestableTedeeCloudBridgeHandler handler = new TestableTedeeCloudBridgeHandler(bridge, client);
        try {
            handler.initialize();
            verify(keypad, timeout(5000)).updateAccessoryData(any(), any());
            verify(doorSensor, timeout(5000)).updateAccessoryData(any(), any());

            // A configuration change disposes and initializes the bridge handler, but not its children.
            handler.dispose();
            handler.initialize();

            verify(keypad, timeout(5000).times(2)).updateAccessoryData(any(), any());
            verify(doorSensor, timeout(5000).times(2)).updateAccessoryData(any(), any());
        } finally {
            handler.dispose();
        }
    }

    @Test
    void shouldMarkRegisteredDoorSensorMissingFromResponseAsGone() throws Exception {
        HttpClient client = clientReturning("{\"result\":[]}");
        Request doorSensorsRequest = mock(Request.class, RETURNS_SELF);
        ContentResponse doorSensorsResponse = response(HttpStatus.OK_200,
                "{\"result\":{\"doorSensors\":[{\"id\":456,\"name\":\"Front door sensor\"}]}}");
        when(client.newRequest(DOOR_SENSORS_URL)).thenReturn(doorSensorsRequest);
        when(doorSensorsRequest.send()).thenReturn(doorSensorsResponse);
        TedeeDoorSensorHandler presentSensor = mock(TedeeDoorSensorHandler.class);
        TedeeDoorSensorHandler missingSensor = mock(TedeeDoorSensorHandler.class);

        TestableTedeeCloudBridgeHandler handler = handler(client);
        handler.registerAccessoryHandler(presentSensor, 456);
        handler.registerAccessoryHandler(missingSensor, 789);
        try {
            handler.initialize();

            verify(presentSensor, timeout(5000)).updateAccessoryData(any(), any());
            verify(missingSensor, timeout(5000)).updateAccessoryMissing(anyInt());
            verify(presentSensor, never()).updateAccessoryMissing(anyInt());
        } finally {
            handler.dispose();
        }
    }

    /**
     * Mocks an initialized accessory handler whose registration with the bridge is real.
     */
    private static <H extends TedeeCloudAccessoryHandler<?>> H accessoryHandler(Class<H> type, int id) {
        H accessoryHandler = mock(type);
        when(accessoryHandler.getAccessoryId()).thenReturn(id);
        doCallRealMethod().when(accessoryHandler).registerWith(any());
        return accessoryHandler;
    }

    private static Thing childThing(TedeeCloudAccessoryHandler<?> accessoryHandler) {
        Thing thing = mock(Thing.class);
        when(thing.getHandler()).thenReturn(accessoryHandler);
        return thing;
    }

    @Test
    void shouldNotStartRefreshWhileAnotherIsInFlight() throws Exception {
        HttpClient client = mock(HttpClient.class);
        Request locksRequest = mock(Request.class, RETURNS_SELF);
        Request keypadsRequest = mock(Request.class, RETURNS_SELF);
        ContentResponse locksResponse = response(HttpStatus.OK_200,
                "{\"result\":[{\"id\":123,\"name\":\"Front door\"}]}");
        ContentResponse keypadsResponse = response(HttpStatus.OK_200,
                "{\"result\":[{\"id\":456,\"isConnected\":true}]}");
        CountDownLatch firstKeypadRequestStarted = new CountDownLatch(1);
        CountDownLatch releaseFirstKeypadRequest = new CountDownLatch(1);
        AtomicInteger keypadRequestCount = new AtomicInteger();
        when(client.newRequest(LOCKS_URL)).thenReturn(locksRequest);
        when(client.newRequest(KEYPADS_URL)).thenReturn(keypadsRequest);
        when(locksRequest.send()).thenReturn(locksResponse);
        when(keypadsRequest.send()).thenAnswer(invocation -> {
            if (keypadRequestCount.incrementAndGet() == 1) {
                firstKeypadRequestStarted.countDown();
                releaseFirstKeypadRequest.await(10, TimeUnit.SECONDS);
            }
            return keypadsResponse;
        });
        TedeeKeypadHandler keypad = mock(TedeeKeypadHandler.class);

        TestableTedeeCloudBridgeHandler handler = handler(client);
        handler.registerAccessoryHandler(keypad, 456);
        try {
            handler.initialize();
            assertTrue(firstKeypadRequestStarted.await(5, TimeUnit.SECONDS));

            handler.refreshDevices();
            handler.refreshDevices();

            // The queued refresh is due after 500 ms; it must wait for the refresh in flight.
            verify(client, after(2000).times(1)).newRequest(LOCKS_URL);

            releaseFirstKeypadRequest.countDown();

            verify(keypad, timeout(5000).times(2)).updateAccessoryData(any(), any());
            verify(client, after(1000).times(2)).newRequest(LOCKS_URL);
        } finally {
            releaseFirstKeypadRequest.countDown();
            handler.dispose();
        }
    }

    private static HttpClient clientReturning(String keypadsContent) throws Exception {
        HttpClient client = mock(HttpClient.class);
        Request locksRequest = mock(Request.class, RETURNS_SELF);
        Request keypadsRequest = mock(Request.class, RETURNS_SELF);
        ContentResponse locksResponse = response(HttpStatus.OK_200,
                "{\"result\":[{\"id\":123,\"name\":\"Front door\"}]}");
        ContentResponse keypadsResponse = response(HttpStatus.OK_200, keypadsContent);
        when(client.newRequest(LOCKS_URL)).thenReturn(locksRequest);
        when(client.newRequest(KEYPADS_URL)).thenReturn(keypadsRequest);
        when(locksRequest.send()).thenReturn(locksResponse);
        when(keypadsRequest.send()).thenReturn(keypadsResponse);
        return client;
    }

    private static ContentResponse response(int status, String content) {
        ContentResponse response = mock(ContentResponse.class);
        when(response.getStatus()).thenReturn(status);
        when(response.getContentAsString()).thenReturn(content);
        return response;
    }

    private static TestableTedeeCloudBridgeHandler handler(HttpClient client) {
        return new TestableTedeeCloudBridgeHandler(mock(Bridge.class), client);
    }

    private static final class TestableTedeeCloudBridgeHandler extends TedeeCloudBridgeHandler {
        private final TedeeCloudConfiguration configuration = new TedeeCloudConfiguration();
        private final CountDownLatch online = new CountDownLatch(1);
        private ThingStatus lastStatus = ThingStatus.UNKNOWN;

        TestableTedeeCloudBridgeHandler(Bridge bridge, HttpClient client) {
            super(bridge, client);
            configuration.personalAccessKey = "personal-key";
        }

        @Override
        protected <T> T getConfigAs(Class<T> configClass) {
            return configClass.cast(configuration);
        }

        @Override
        protected void updateStatus(ThingStatus status) {
            lastStatus = status;
            if (status == ThingStatus.ONLINE) {
                online.countDown();
            }
        }
    }
}
