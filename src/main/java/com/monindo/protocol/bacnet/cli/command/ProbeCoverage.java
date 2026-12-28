package com.monindo.protocol.bacnet.cli.command;

import java.util.Map;
import java.util.TreeMap;

/**
 * What the checks of a device cover: each operation of the client is in one of these tables. A test compares them with
 * the client, so that a new operation is checked or left out on purpose.
 */
final class ProbeCoverage {

    /** The operations that {@code probe} uses, with the check of each one. */
    static final Map<String, String> READ = table(
            "discover", "discovery",
            "whoHas", "who-has",
            "discoverRouters", "routers",
            "discoverNetworkNumber", "routers",
            "readProperty", "device-identity",
            "readPropertyMultiple", "read-property-multiple",
            "readBatch", "read-batch",
            "readObjectList", "object-list",
            "monitor", "monitor",
            "subscribeCov", "cov",
            "subscribeCovMultiple", "cov-multiple",
            "readRange", "trend-logs",
            "getEventInformation", "events",
            "getAlarmSummary", "events",
            "getEnrollmentSummary", "events",
            "atomicReadFile", "files",
            "atomicReadFileRecords", "files",
            "auditLogQuery", "audit-logs",
            "readBroadcastDistributionTable", "bbmd-tables",
            "readForeignDeviceTable", "bbmd-tables");

    /** The operations that change a device: {@code probe} never uses them. */
    static final Map<String, String> CHANGE = table(
            "writeProperty", "reversible",
            "relinquish", "reversible",
            "writePropertyMultiple", "reversible",
            "writeGroup", "reversible",
            "createObject", "creation",
            "deleteObject", "creation",
            "addListElement", "creation",
            "removeListElement", "creation",
            "atomicWriteFile", "disruptive",
            "atomicWriteFileRecords", "disruptive",
            "acknowledgeAlarm", "disruptive",
            "timeSynchronization", "disruptive",
            "utcTimeSynchronization", "disruptive",
            "deviceCommunicationControl", "disruptive",
            "reinitializeDevice", "disruptive");

    /** The operations that no check of a device uses, with the reason. */
    static final Map<String, String> EXCLUDED = table(
            "lifeSafetyOperation", "acts on equipment that protects people",
            "broadcastTimeSynchronization", "reaches devices that nobody chose",
            "broadcastUtcTimeSynchronization", "reaches devices that nobody chose",
            "broadcastWriteGroup", "reaches devices that nobody chose",
            "broadcastWhoAmI", "reaches devices that nobody chose",
            "broadcastYouAre", "reaches devices that nobody chose",
            "discoverNetwork", "reaches devices that nobody chose",
            "privateTransfer", "only the vendor knows the effect",
            "sendPrivateTransfer", "only the vendor knows the effect",
            "writeBroadcastDistributionTable", "can cut a site in two",
            "deleteForeignDeviceEntry", "can cut a site in two",
            "textMessage", "no read shows the effect",
            "sendTextMessage", "no read shows the effect",
            "auditNotification", "no read shows the effect",
            "sendAuditNotification", "no read shows the effect",
            "authRequest", "needs a secret",
            "eventNotifications", "needs an event that a check cannot cause",
            "receivedMessages", "needs an event that a check cannot cause",
            "discoveredDevices", "needs an event that a check cannot cause");

    /** The operations of the client that send no request of their own to a device. */
    static final Map<String, String> LOCAL = table(
            "builder", "makes the client",
            "connect", "opens the client",
            "disconnect", "closes the client",
            "close", "closes the client",
            "isConnected", "state of the client",
            "getState", "state of the client",
            "statistics", "state of the client",
            "knownDevice", "address cache",
            "registerDevice", "address cache",
            "forgetDevice", "address cache",
            "resolve", "used by each check");

    private ProbeCoverage() {
    }

    private static Map<String, String> table(String... pairs) {
        Map<String, String> m = new TreeMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            m.put(pairs[i], pairs[i + 1]);
        }
        return Map.copyOf(m);
    }
}
