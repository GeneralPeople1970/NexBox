package com.nexbox.core.fake.service;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

final class AppOpsActiveOperationRegistry {
    private static final Object LOCK = new Object();
    private static final WeakHashMap<Object, TokenOperations> ACTIVE = new WeakHashMap<>();

    private AppOpsActiveOperationRegistry() { }

    static void removeClientToken(Object clientToken) {
        if (clientToken == null) return;
        synchronized (LOCK) {
            ACTIVE.remove(clientToken);
            LOCK.notifyAll();
        }
    }

    static StartReservation reserveStart(Object clientToken, Owner owner, int operationCode,
            int requestedUid, String packageName, String attributionTag, boolean deviceSpecific,
            int deviceId, int hostUid, String hostPackageName) throws InterruptedException {
        if (clientToken == null || owner == null || packageName == null
                || hostPackageName == null) return null;
        OperationIdentity identity = new OperationIdentity(owner, operationCode, requestedUid,
                packageName, attributionTag, deviceSpecific, deviceId);
        InactiveIdentity inactiveIdentity = new InactiveIdentity(owner, operationCode, requestedUid,
                packageName, deviceSpecific, deviceId);
        HostOperationIdentity hostIdentity = new HostOperationIdentity(owner, operationCode,
                hostUid, hostPackageName, deviceSpecific, deviceId);
        synchronized (LOCK) {
            TokenOperations operations = tokenOperations(clientToken);
            HostCounts counts = hostCounts(operations, hostIdentity);
            try {
                while (counts.pendingFinishes > 0) {
                    LOCK.wait();
                    operations = tokenOperations(clientToken);
                    counts = hostCounts(operations, hostIdentity);
                }
            } catch (InterruptedException interrupted) {
                try {
                    prune(clientToken, operations, hostIdentity);
                } finally {
                    LOCK.notifyAll();
                }
                throw interrupted;
            }
            Counts activeCounts = operations.active.get(identity);
            if (activeCounts == null) {
                activeCounts = new Counts();
                operations.active.put(identity, activeCounts);
            }
            StartReservation reservation = new StartReservation(clientToken, operations,
                    identity, activeCounts, inactiveIdentity, hostIdentity, counts);
            activeCounts.pendingStarts++;
            counts.pendingStarts++;
            return reservation;
        }
    }

    static FinishReservation reserveFinish(Object clientToken, Owner owner, int operationCode,
            int requestedUid, String packageName, String attributionTag, boolean deviceSpecific,
            int deviceId, int hostUid, String hostPackageName) throws InterruptedException {
        if (clientToken == null || owner == null || packageName == null
                || hostPackageName == null) return null;
        OperationIdentity identity = new OperationIdentity(owner, operationCode, requestedUid,
                packageName, attributionTag, deviceSpecific, deviceId);
        InactiveIdentity inactiveIdentity = new InactiveIdentity(owner, operationCode, requestedUid,
                packageName, deviceSpecific, deviceId);
        HostOperationIdentity hostIdentity = new HostOperationIdentity(owner, operationCode,
                hostUid, hostPackageName, deviceSpecific, deviceId);
        synchronized (LOCK) {
            TokenOperations operations = ACTIVE.get(clientToken);
            if (operations == null) return null;
            HostCounts counts = operations.host.get(hostIdentity);
            while (counts != null && (counts.pendingStarts > 0 || counts.pendingFinishes > 0)) {
                LOCK.wait();
                operations = ACTIVE.get(clientToken);
                if (operations == null) return null;
                counts = operations.host.get(hostIdentity);
            }
            Counts activeCounts = operations.active.get(identity);
            if (activeCounts != null && activeCounts.active > 0) {
                HostCounts pendingCounts = hostCounts(operations, hostIdentity);
                FinishReservation reservation = new FinishReservation(clientToken, operations,
                        identity, activeCounts, null, hostIdentity, pendingCounts, true);
                activeCounts.active--;
                activeCounts.pendingFinishes++;
                pendingCounts.pendingFinishes++;
                return reservation;
            }
            Long inactiveCount = operations.inactive.get(inactiveIdentity);
            if (inactiveCount == null || inactiveCount <= 0L) return null;
            FinishReservation reservation = new FinishReservation(clientToken, operations, null,
                    null, inactiveIdentity, null, null, false);
            if (inactiveCount == 1L) operations.inactive.remove(inactiveIdentity);
            else operations.inactive.put(inactiveIdentity, inactiveCount - 1L);
            prune(clientToken, operations, hostIdentity);
            return reservation;
        }
    }

    private static TokenOperations tokenOperations(Object clientToken) {
        TokenOperations operations = ACTIVE.get(clientToken);
        if (operations == null) {
            operations = new TokenOperations();
            ACTIVE.put(clientToken, operations);
        }
        return operations;
    }

    private static HostCounts hostCounts(TokenOperations operations,
            HostOperationIdentity identity) {
        HostCounts counts = operations.host.get(identity);
        if (counts == null) {
            counts = new HostCounts();
            operations.host.put(identity, counts);
        }
        return counts;
    }

    private static void completeStart(StartReservation reservation, boolean active) {
        synchronized (LOCK) {
            boolean retained = ACTIVE.get(reservation.clientToken) == reservation.operations;
            try {
                if (retained && active) reservation.activeCounts.active++;
                else if (retained) {
                    addInactive(reservation.operations, reservation.inactiveIdentity);
                }
            } finally {
                reservation.activeCounts.pendingStarts--;
                reservation.hostCounts.pendingStarts--;
                if (retained && reservation.activeCounts.active == 0
                        && reservation.activeCounts.pendingStarts == 0
                        && reservation.activeCounts.pendingFinishes == 0) {
                    reservation.operations.active.remove(reservation.identity);
                }
                try {
                    prune(reservation.clientToken, reservation.operations,
                            reservation.hostIdentity);
                } finally {
                    LOCK.notifyAll();
                }
            }
        }
    }

    private static void rollbackStart(StartReservation reservation) {
        synchronized (LOCK) {
            boolean retained = ACTIVE.get(reservation.clientToken) == reservation.operations;
            reservation.activeCounts.pendingStarts--;
            reservation.hostCounts.pendingStarts--;
            if (retained && reservation.activeCounts.active == 0
                    && reservation.activeCounts.pendingStarts == 0
                    && reservation.activeCounts.pendingFinishes == 0) {
                reservation.operations.active.remove(reservation.identity);
            }
            try {
                prune(reservation.clientToken, reservation.operations, reservation.hostIdentity);
            } finally {
                LOCK.notifyAll();
            }
        }
    }

    private static void completeFinish(FinishReservation reservation, boolean success) {
        synchronized (LOCK) {
            boolean retained = ACTIVE.get(reservation.clientToken) == reservation.operations;
            try {
                if (retained && !success) reservation.activeCounts.active++;
            } finally {
                reservation.activeCounts.pendingFinishes--;
                reservation.hostCounts.pendingFinishes--;
                if (retained && reservation.activeCounts.active == 0
                        && reservation.activeCounts.pendingStarts == 0
                        && reservation.activeCounts.pendingFinishes == 0) {
                    reservation.operations.active.remove(reservation.identity);
                }
                try {
                    prune(reservation.clientToken, reservation.operations,
                            reservation.hostIdentity);
                } finally {
                    LOCK.notifyAll();
                }
            }
        }
    }

    private static void restoreInactive(FinishReservation reservation) {
        synchronized (LOCK) {
            if (ACTIVE.get(reservation.clientToken) == reservation.operations) {
                addInactive(reservation.operations, reservation.inactiveIdentity);
            }
            LOCK.notifyAll();
        }
    }

    private static void addInactive(TokenOperations operations, InactiveIdentity identity) {
        Long count = operations.inactive.get(identity);
        if (count == null) operations.inactive.put(identity, 1L);
        else if (count < Long.MAX_VALUE) operations.inactive.put(identity, count + 1L);
    }

    private static void prune(Object clientToken, TokenOperations operations,
            HostOperationIdentity hostIdentity) {
        HostCounts hostCounts = operations.host.get(hostIdentity);
        if (hostCounts != null && hostCounts.pendingStarts == 0
                && hostCounts.pendingFinishes == 0) {
            operations.host.remove(hostIdentity);
        }
        if (operations.isEmpty()) ACTIVE.remove(clientToken);
    }

    static final class Owner {
        private final int pid;
        private final Object processToken;
        private final String packageName;
        private final int virtualUid;
        private final int userId;
        private final long generation;

        Owner(int pid, Object processToken, String packageName, int virtualUid, int userId,
                long generation) {
            this.pid = pid;
            this.processToken = processToken;
            this.packageName = packageName;
            this.virtualUid = virtualUid;
            this.userId = userId;
            this.generation = generation;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof Owner)) return false;
            Owner owner = (Owner) other;
            return pid == owner.pid && processToken == owner.processToken
                    && virtualUid == owner.virtualUid && userId == owner.userId
                    && generation == owner.generation && packageName.equals(owner.packageName);
        }

        @Override
        public int hashCode() {
            int result = pid;
            result = 31 * result + System.identityHashCode(processToken);
            result = 31 * result + packageName.hashCode();
            result = 31 * result + virtualUid;
            result = 31 * result + userId;
            result = 31 * result + (int) (generation ^ (generation >>> 32));
            return result;
        }
    }

    static final class FinishReservation {
        private final Object clientToken;
        private final TokenOperations operations;
        private final OperationIdentity identity;
        private final Counts activeCounts;
        private final InactiveIdentity inactiveIdentity;
        private final HostOperationIdentity hostIdentity;
        private final HostCounts hostCounts;
        private final boolean active;
        private boolean completed;

        private FinishReservation(Object clientToken, TokenOperations operations,
                OperationIdentity identity, Counts activeCounts, InactiveIdentity inactiveIdentity,
                HostOperationIdentity hostIdentity, HostCounts hostCounts, boolean active) {
            this.clientToken = clientToken;
            this.operations = operations;
            this.identity = identity;
            this.activeCounts = activeCounts;
            this.inactiveIdentity = inactiveIdentity;
            this.hostIdentity = hostIdentity;
            this.hostCounts = hostCounts;
            this.active = active;
        }

        boolean requiresSystemFinish() {
            return active;
        }

        void commit() {
            synchronized (this) {
                if (completed) return;
                completed = true;
            }
            if (active) completeFinish(this, true);
        }

        void rollback() {
            synchronized (this) {
                if (completed) return;
                completed = true;
            }
            if (active) {
                completeFinish(this, false);
            } else {
                restoreInactive(this);
            }
        }
    }

    static final class StartReservation {
        private final Object clientToken;
        private final TokenOperations operations;
        private final OperationIdentity identity;
        private final Counts activeCounts;
        private final InactiveIdentity inactiveIdentity;
        private final HostOperationIdentity hostIdentity;
        private final HostCounts hostCounts;
        private boolean completed;

        private StartReservation(Object clientToken, TokenOperations operations,
                OperationIdentity identity, Counts activeCounts,
                InactiveIdentity inactiveIdentity, HostOperationIdentity hostIdentity,
                HostCounts hostCounts) {
            this.clientToken = clientToken;
            this.operations = operations;
            this.identity = identity;
            this.activeCounts = activeCounts;
            this.inactiveIdentity = inactiveIdentity;
            this.hostIdentity = hostIdentity;
            this.hostCounts = hostCounts;
        }

        void commit(boolean active) {
            synchronized (this) {
                if (completed) return;
                completed = true;
            }
            completeStart(this, active);
        }

        void rollback() {
            synchronized (this) {
                if (completed) return;
                completed = true;
            }
            rollbackStart(this);
        }
    }

    private static final class OperationIdentity {
        private final Owner owner;
        private final int operationCode;
        private final int requestedUid;
        private final String packageName;
        private final String attributionTag;
        private final boolean deviceSpecific;
        private final int deviceId;

        OperationIdentity(Owner owner, int operationCode, int requestedUid, String packageName,
                String attributionTag, boolean deviceSpecific, int deviceId) {
            this.owner = owner;
            this.operationCode = operationCode;
            this.requestedUid = requestedUid;
            this.packageName = packageName;
            this.attributionTag = attributionTag;
            this.deviceSpecific = deviceSpecific;
            this.deviceId = deviceId;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof OperationIdentity)) return false;
            OperationIdentity identity = (OperationIdentity) other;
            return owner.equals(identity.owner) && operationCode == identity.operationCode
                    && requestedUid == identity.requestedUid
                    && packageName.equals(identity.packageName)
                    && equal(attributionTag, identity.attributionTag)
                    && deviceSpecific == identity.deviceSpecific && deviceId == identity.deviceId;
        }

        @Override
        public int hashCode() {
            int result = owner.hashCode();
            result = 31 * result + operationCode;
            result = 31 * result + requestedUid;
            result = 31 * result + packageName.hashCode();
            result = 31 * result + (attributionTag == null ? 0 : attributionTag.hashCode());
            result = 31 * result + (deviceSpecific ? 1 : 0);
            result = 31 * result + deviceId;
            return result;
        }

        private static boolean equal(Object left, Object right) {
            return left == null ? right == null : left.equals(right);
        }
    }

    private static final class Counts {
        private int active;
        private int pendingStarts;
        private int pendingFinishes;
    }

    private static final class TokenOperations {
        private final Map<OperationIdentity, Counts> active = new HashMap<>();
        private final Map<InactiveIdentity, Long> inactive = new HashMap<>();
        private final Map<HostOperationIdentity, HostCounts> host = new HashMap<>();

        boolean isEmpty() {
            return active.isEmpty() && inactive.isEmpty() && host.isEmpty();
        }
    }

    private static final class HostCounts {
        private int pendingStarts;
        private int pendingFinishes;
    }

    private static final class HostOperationIdentity {
        private final Owner owner;
        private final int operationCode;
        private final int hostUid;
        private final String hostPackageName;
        private final boolean deviceSpecific;
        private final int deviceId;

        HostOperationIdentity(Owner owner, int operationCode, int hostUid,
                String hostPackageName, boolean deviceSpecific, int deviceId) {
            this.owner = owner;
            this.operationCode = operationCode;
            this.hostUid = hostUid;
            this.hostPackageName = hostPackageName;
            this.deviceSpecific = deviceSpecific;
            this.deviceId = deviceId;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof HostOperationIdentity)) return false;
            HostOperationIdentity identity = (HostOperationIdentity) other;
            return owner.equals(identity.owner) && operationCode == identity.operationCode
                    && hostUid == identity.hostUid
                    && hostPackageName.equals(identity.hostPackageName)
                    && deviceSpecific == identity.deviceSpecific && deviceId == identity.deviceId;
        }

        @Override
        public int hashCode() {
            int result = owner.hashCode();
            result = 31 * result + operationCode;
            result = 31 * result + hostUid;
            result = 31 * result + hostPackageName.hashCode();
            result = 31 * result + (deviceSpecific ? 1 : 0);
            result = 31 * result + deviceId;
            return result;
        }
    }

    private static final class InactiveIdentity {
        private final Owner owner;
        private final int operationCode;
        private final int requestedUid;
        private final String packageName;
        private final boolean deviceSpecific;
        private final int deviceId;

        InactiveIdentity(Owner owner, int operationCode, int requestedUid, String packageName,
                boolean deviceSpecific, int deviceId) {
            this.owner = owner;
            this.operationCode = operationCode;
            this.requestedUid = requestedUid;
            this.packageName = packageName;
            this.deviceSpecific = deviceSpecific;
            this.deviceId = deviceId;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof InactiveIdentity)) return false;
            InactiveIdentity identity = (InactiveIdentity) other;
            return owner.equals(identity.owner) && operationCode == identity.operationCode
                    && requestedUid == identity.requestedUid
                    && packageName.equals(identity.packageName)
                    && deviceSpecific == identity.deviceSpecific && deviceId == identity.deviceId;
        }

        @Override
        public int hashCode() {
            int result = owner.hashCode();
            result = 31 * result + operationCode;
            result = 31 * result + requestedUid;
            result = 31 * result + packageName.hashCode();
            result = 31 * result + (deviceSpecific ? 1 : 0);
            result = 31 * result + deviceId;
            return result;
        }
    }
}
