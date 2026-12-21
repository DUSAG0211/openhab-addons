# Tedee Binding

This binding integrates [Tedee](https://tedee.com) smart locks, keypads and door sensors.

Locks can be connected through the local Tedee Bridge API, the Tedee Cloud API, or both at the same time.
Keypads and door sensors are only available through the Cloud API.
The Tedee Bridge itself always needs internet access to refresh the access certificates of its paired devices.

## Supported Things

| Thing Type     | Bridge                           | Description                                         |
|----------------|----------------------------------|-----------------------------------------------------|
| `local-bridge` | —                                | Tedee Bridge, accessed through its local HTTP API   |
| `cloud-bridge` | —                                | Tedee account, accessed through the Tedee Cloud API |
| `lock`         | `local-bridge` or `cloud-bridge` | Tedee lock                                          |
| `keypad`       | `cloud-bridge`                   | Tedee keypad                                        |
| `door-sensor`  | `cloud-bridge`                   | Tedee door sensor                                   |

## Discovery

Both bridges discover their locks.
The Cloud Bridge also discovers the keypads and door sensors of the account.

## Thing Configuration

### Local Bridge

| Parameter      | Type     | Required | Default | Description                                           |
|----------------|----------|----------|---------|-------------------------------------------------------|
| `ip`           | text     | Yes      | —       | IP address of the Tedee Bridge                        |
| `port`         | integer  | No       | `80`    | HTTP port of the Tedee Bridge                         |
| `apiToken`     | password | Yes      | —       | API token of the Tedee Bridge, shown in the Tedee app |
| `pollInterval` | integer  | No       | `300`   | Bridge status check interval in seconds               |

### Cloud Bridge

| Parameter           | Type     | Required | Default | Description                                               |
|---------------------|----------|----------|---------|-----------------------------------------------------------|
| `personalAccessKey` | password | Yes      | —       | Personal Access Key, created in the Tedee web portal      |
| `pollInterval`      | integer  | No       | `300`   | Polling interval in seconds for status and accessories    |

### Lock

| Parameter      | Type    | Required | Default | Description                       |
|----------------|---------|----------|---------|-----------------------------------|
| `deviceId`     | integer | Yes      | —       | Numeric Tedee device ID           |
| `pollInterval` | integer | No       | `300`   | Lock polling interval in seconds  |

### Keypad and Door Sensor

| Thing Type    | Parameter      | Type    | Required | Description                  |
|---------------|----------------|---------|----------|------------------------------|
| `keypad`      | `keypadId`     | integer | Yes      | Numeric Tedee keypad ID      |
| `door-sensor` | `doorSensorId` | integer | Yes      | Numeric Tedee door sensor ID |

Keypads and door sensors are paired with a lock in the Tedee app or web portal and cannot be configured further in openHAB.
Their state is polled by the Cloud Bridge.

## Channels

### Lock

| Channel                      | Type   | Read/Write | Description                                                              |
|------------------------------|--------|------------|--------------------------------------------------------------------------|
| `lock`                       | Switch | RW         | `ON` locks, `OFF` unlocks                                                |
| `action`                     | String | W          | `LOCK`, `UNLOCK`, `UNLOCK_NO_PULL`, `UNLOCK_OR_PULL` or `PULL`           |
| `state`                      | String | R          | Lock state, see below                                                    |
| `door-state`                 | String | R          | `OPEN`, `CLOSED`, `UNKNOWN` or `NOT_PAIRED`, reported by a paired sensor |
| `battery`                    | Number | R          | Battery level in percent                                                 |
| `charging`                   | Switch | R          | Whether the lock is charging                                             |
| `jammed`                     | Switch | R          | Whether the lock reports a jam                                           |
| `connected`                  | Switch | R          | Whether the lock is connected to its bridge                              |
| `pin-result`                 | String | R          | Result of the last `createPin` action                                    |
| `auto-lock-enabled`          | Switch | R          | Automatic lock enabled                                                   |
| `auto-lock-delay`            | Number | R          | Automatic lock delay                                                     |
| `auto-lock-implicit-enabled` | Switch | R          | Implicit automatic lock enabled                                          |
| `auto-lock-implicit-delay`   | Number | R          | Implicit automatic lock delay                                            |
| `pull-spring-enabled`        | Switch | R          | Pull spring enabled                                                      |
| `pull-spring-duration`       | Number | R          | Pull spring duration                                                     |
| `auto-pull-spring-enabled`   | Switch | R          | Automatic pull spring enabled                                            |
| `postponed-lock-enabled`     | Switch | R          | Postponed lock enabled                                                   |
| `postponed-lock-delay`       | Number | R          | Postponed lock delay                                                     |
| `button-lock-enabled`        | Switch | R          | Locking with the button enabled                                          |
| `button-unlock-enabled`      | Switch | R          | Unlocking with the button enabled                                        |

The `state` channel reports `UNCALIBRATED`, `CALIBRATION`, `OPEN`, `PARTIALLY_OPEN`, `OPENING`, `CLOSING`, `CLOSED`, `PULL_SPRING`, `PULLING`, `UNPULLING` or `UNKNOWN`.

If automatic pull spring is enabled on the lock, `UNLOCK` also pulls the spring; `UNLOCK_NO_PULL` unlocks without pulling.
`UNLOCK_OR_PULL` lets the lock decide, based on its position, whether to unlock or to pull.
Tedee confirms an operation as soon as it has started; the resulting state follows by webhook or polling.

A `REFRESH` command to any lock channel reads the complete lock state again.

### Keypad and Door Sensor

| Channel            | Thing Type                | Type   | Description                     |
|--------------------|---------------------------|--------|---------------------------------|
| `battery`          | `keypad`, `door-sensor`   | Number | Battery level in percent        |
| `connected-lock`   | `keypad`, `door-sensor`   | String | Name of the paired lock         |
| `keypad-connected` | `keypad`                  | Switch | Whether the keypad is connected |

All channels are read-only.
Tedee omits battery readings older than 30 days; `battery` is then `UNDEF`.
The open/closed state measured by a door sensor is reported by the paired lock on its `door-state` channel.

Lock, keypad and door sensor Things have the properties `name`, `serialNumber`, `deviceType` and `firmwareVersion`.

## PIN Creation

PINs are created on a lock with the `createPin` Thing action, through either bridge.
The PIN is passed to the binding directly; it is never sent as an Item command, so it appears neither on the event bus nor in `events.log`.

| Action                                                                          | Description                         |
|---------------------------------------------------------------------------------|-------------------------------------|
| `createPin(pin, alias)`                                                         | Creates a PIN that is always valid  |
| `createPin(pin, alias, startDate, endDate, dayStartTime, dayEndTime, weekdays)` | Creates a PIN for an access window  |

All parameters are strings.
Each access window parameter is optional; `null` or an empty string means no limit.

| Parameter                    | Format                                                                            |
|------------------------------|-----------------------------------------------------------------------------------|
| `startDate`, `endDate`       | ISO-8601 date-time, for example `2026-01-01T08:00` or `2026-01-01T08:00:00+01:00` |
| `dayStartTime`, `dayEndTime` | time of day, for example `08:00` or `18:30:00`                                    |
| `weekdays`                   | day numbers from `1` (Monday) to `7` (Sunday), for example `1,2,5`                |

A date without offset uses the time zone of openHAB's regional settings.
Daily times are applied by the lock in its own time zone.
`endDate` must be after `startDate`.

The request is checked against the rules of the API used by the lock's bridge before it is sent:

| Parameter                    | Local Bridge                                  | Cloud                                                                   |
|------------------------------|-----------------------------------------------|-------------------------------------------------------------------------|
| `pin`                        | 5 to 8 digits                                 | 5 to 8 digits, at least 3 different digits, no ascending or descending run |
| `alias`                      | optional, at most 32 bytes                    | required                                                                |
| `startDate`, `endDate`       | between 1970 and 2038                         | any date                                                                |
| `dayStartTime`, `dayEndTime` | `dayEndTime` must not be before `dayStartTime` | no further restriction                                                 |

The action returns `CREATED` or an error with its reason, for example `ERROR: invalid PIN request: an alias is required by the Tedee Cloud API`.
The same text is published on the `pin-result` channel; neither contains the PIN.

Rules DSL:

```java
val tedee = getActions("tedee", "tedee:lock:home:frontdoor")
val result = tedee.createPin("827364", "Cleaner", "2026-01-01T00:00", "2026-06-30T23:59", "08:00", "18:00", "1,2,3,4,5")
logInfo("tedee", "PIN creation: " + result)
```

JavaScript:

```javascript
const tedee = actions.thingActions("tedee", "tedee:lock:home:frontdoor");
const result = tedee.createPin("827364", "Cleaner");
```

In UI rules, the actions are available as Thing actions of the lock.

## Local Webhooks

The Local Bridge registers a callback on the Tedee Bridge, so lock changes are applied immediately instead of at the next poll.
The callback points to `http://<openHAB IP>:<port>/tedee/webhook`, using openHAB's primary IPv4 address, which therefore must be reachable from the Tedee Bridge.
Stale callbacks of the binding are removed.

The binding processes the events `lock-status-changed`, `device-connection-changed`, `device-battery-level-changed`, `device-battery-start-charging`, `device-battery-stop-charging`, `device-battery-fully-charged` and `device-settings-changed`.
Polling remains active as a fallback.

## Security

- The API token and the Personal Access Key give full control over the locks. Keep them out of repositories, screenshots and logs.
- The local API is plain HTTP. The binding never sends the API token itself, only a hash of it combined with the current time.
- Each Local Bridge generates a random secret that the Tedee Bridge sends with every webhook. Webhooks without a matching secret are rejected.
- A PIN written into a rule or script is stored there in plaintext. Restrict access to the rule files, or read the PIN from another source.

## Full Example

The same lock can be configured on both bridges; the two Things are independent.

### `tedee.things`

```java
Bridge tedee:local-bridge:home "Tedee Bridge" [ ip="192.168.1.50", apiToken="YOUR_API_TOKEN" ] {
    Thing lock frontdoor "Front Door" [ deviceId=123456 ]
}

Bridge tedee:cloud-bridge:account "Tedee Cloud" [ personalAccessKey="YOUR_PERSONAL_ACCESS_KEY" ] {
    Thing lock frontdoor-cloud "Front Door (Cloud)" [ deviceId=123456 ]
    Thing keypad frontdoor-keypad "Front Door Keypad" [ keypadId=987654 ]
    Thing door-sensor frontdoor-sensor "Front Door Sensor" [ doorSensorId=765432 ]
}
```

### `tedee.items`

```java
Switch TedeeFrontDoorLock      "Front Door Lock"              {channel="tedee:lock:home:frontdoor:lock"}
String TedeeFrontDoorAction    "Front Door Action"            {channel="tedee:lock:home:frontdoor:action"}
String TedeeFrontDoorState     "Front Door State [%s]"        {channel="tedee:lock:home:frontdoor:state"}
String TedeeFrontDoorDoorState "Front Door Door State [%s]"   {channel="tedee:lock:home:frontdoor:door-state"}
Number TedeeFrontDoorBattery   "Front Door Battery [%d %%]"   {channel="tedee:lock:home:frontdoor:battery"}
Switch TedeeFrontDoorJammed    "Front Door Jammed"            {channel="tedee:lock:home:frontdoor:jammed"}
String TedeeFrontDoorPinResult "Front Door PIN Result [%s]"   {channel="tedee:lock:home:frontdoor:pin-result"}
Number TedeeKeypadBattery      "Keypad Battery [%d %%]"       {channel="tedee:keypad:account:frontdoor-keypad:battery"}
Switch TedeeKeypadConnected    "Keypad Connected"             {channel="tedee:keypad:account:frontdoor-keypad:keypad-connected"}
Number TedeeDoorSensorBattery  "Door Sensor Battery [%d %%]"  {channel="tedee:door-sensor:account:frontdoor-sensor:battery"}
```

### `tedee.sitemap`

```perl
sitemap tedee label="Tedee" {
    Frame label="Front Door" {
        Switch item=TedeeFrontDoorLock
        Selection item=TedeeFrontDoorAction mappings=[LOCK="Lock", UNLOCK="Unlock", UNLOCK_NO_PULL="Unlock without pull", PULL="Pull"]
        Text item=TedeeFrontDoorState
        Text item=TedeeFrontDoorDoorState
        Default item=TedeeFrontDoorBattery
        Text item=TedeeFrontDoorJammed
        Text item=TedeeFrontDoorPinResult
    }
    Frame label="Accessories" {
        Default item=TedeeKeypadBattery
        Text item=TedeeKeypadConnected
        Default item=TedeeDoorSensorBattery
    }
}
```

## References

- [Tedee Bridge API documentation](https://github.com/tedee-com/tedee-documentation)
- [Tedee Bridge API webhook events](https://github.com/tedee-com/tedee-documentation/blob/master/bridge-api/webhooks/events.md)
- [Tedee Cloud API](https://api.tedee.com)
