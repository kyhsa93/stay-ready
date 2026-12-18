export interface paths {
    "/api/v1/properties": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["U01"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/properties/{propertyId}/notifications": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["U12"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/properties/{propertyId}/readiness-summary": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["U02"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/properties/{propertyId}/arrivals": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["U03"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/properties/{propertyId}/arrivals/{reservationId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["U04"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/properties/{propertyId}/reservations/{reservationId}/history": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["U05"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/properties/{propertyId}/room-changes/{changeId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["U06"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/properties/{propertyId}/arrivals/{reservationId}/readiness-checks": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["U07"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/properties/{propertyId}/reservations/{reservationId}/readiness-checks/{checkId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["U08"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/properties/{propertyId}/room-changes/{changeId}/proposals/{proposalId}/approval": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["U10"];
        put: operations["U09"];
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/evaluation-runs/{runId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["U11"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/webhooks/pms": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["H01"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/webhooks/housekeeping": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["H02"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/webhooks/access": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["H03"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/webhooks/messaging": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["H04"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/properties/{propertyId}/readiness-checks/{checkId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["B01Get"];
        put: operations["B01Put"];
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
}
export type webhooks = Record<string, never>;
export interface components {
    schemas: {
        Error: {
            code: string;
            message: string;
            changeId?: string;
        };
        Property: {
            id: string;
            name: string;
            timeZone: string;
        };
        NotificationFeed: {
            items: components["schemas"]["Notification"][];
        };
        Notification: {
            eventId: string;
            producer: "pms" | "housekeeping" | "access" | "messaging";
            eventType: "ReservationChanged" | "ReservationCancelled" | "AssignmentChanged" | "RoomConditionChanged" | "AccessGrantPrepared" | "AccessGrantRevoked" | "GuestNoticeDispatched";
            receivedAt: string;
            reservationId: string | null;
            roomId: string | null;
            previousRoomId?: string | null;
            cleaned: boolean | null;
            inspected: boolean | null;
            outOfService: boolean | null;
        };
        Summary: {
            localDate: string;
            asOf: string;
            total: number;
            ready: number;
            notReady: number;
            urgent: number;
        };
        Arrival: {
            reservationId: string;
            checkInAt: string;
            roomId: string | null;
            readiness: "ready" | "not-ready";
            priority: "normal" | "watch" | "urgent";
            reasonCodes: string[];
        };
        Condition: {
            status: "met" | "unmet" | "unknown";
            reasonCode: string | null;
            lastConfirmedAt: string | null;
        };
        Conditions: {
            reservation: components["schemas"]["Condition"];
            assignment: components["schemas"]["Condition"];
            housekeeping: components["schemas"]["Condition"];
            access: components["schemas"]["Condition"];
            notice: components["schemas"]["Condition"];
        };
        Detail: {
            reservationId: string;
            checkInAt: string;
            roomId: string | null;
            readiness: "ready" | "not-ready";
            priority: "normal" | "watch" | "urgent";
            reasonCodes: string[];
            reservationVersion: number;
            lastCheckedAt: string | null;
            conditions: components["schemas"]["Conditions"];
            recommendedAction: string | null;
            activeRoomChangeId: string | null;
        };
        History: {
            event?: components["schemas"]["Notification"] | null;
            occurredAt: string;
            kind: string;
            result: string;
            reason: string | null;
            operationKey: string | null;
            roomChangeId: string | null;
        };
        PropertyPage: {
            items: components["schemas"]["Property"][];
            nextCursor: string | null;
        };
        HistoryPage: {
            items: components["schemas"]["History"][];
            nextCursor: string | null;
        };
        ArrivalPage: {
            items: components["schemas"]["Arrival"][];
            nextCursor: string | null;
        };
        Proposal: {
            id: string;
            roomId: string;
            roomLabel: string;
            expectedReservationVersion: number;
            status: "pending" | "approved" | "invalidated" | "superseded";
        };
        Operation: {
            kind: string;
            status: "scheduled" | "in-flight" | "unknown" | "succeeded" | "transient-failure" | "permanent-failure" | "cancelled";
            lastUpdatedAt: string;
        };
        Change: {
            reservationId: string;
            stage: "review" | "awaiting-confirmations" | "preparing-access" | "dispatching-notice" | "rechecking" | "completed" | "blocked" | "cancelled";
            blockedReason: string | null;
            proposals: components["schemas"]["Proposal"][];
            operations: components["schemas"]["Operation"][];
        };
        Check: {
            id: string;
            status: "pending";
            requestedAt: string;
        } | {
            id: string;
            status: "failed";
            requestedAt: string;
            reasonCode: string;
        } | {
            id: string;
            status: "superseded";
            requestedAt: string;
            supersededByCheckId: string;
        } | {
            id: string;
            status: "completed";
            requestedAt: string;
            checkedAt: string;
            readiness: "ready" | "not-ready";
            conditions: components["schemas"]["Conditions"];
        } | {
            id: string;
            status: "completed";
            requestedAt: string;
            checkedAt: string;
            readiness: "excluded";
        };
        Decision: {
            expectedReservationVersion: number;
        };
        Approval: {
            changeId: string;
            proposalId: string;
            roomId: string;
            expectedReservationVersion: number;
            approvedAt: string;
            changeHref: string;
        };
        BatchRequest: {
            localDate: string;
        };
        Batch: {
            id: string;
            status: "pending" | "succeeded" | "failed";
            updatedAt: string;
        };
        Metric: {
            numerator: number;
            denominator: number;
            value: number | null;
        };
        Comparison: {
            exceptionFraction: number;
            reviewSeconds: number;
            method: "full-review" | "exception-review";
            metrics: {
                "on-time-readiness": components["schemas"]["Metric"];
                "review-time-reduction": components["schemas"]["Metric"];
                "automatic-resolution": components["schemas"]["Metric"];
                "miss-rate": components["schemas"]["Metric"];
                "false-alarm-rate": components["schemas"]["Metric"];
            };
        };
        Case: {
            kind: string;
            reservationId: string;
            problemId: string | null;
            noticeId?: string | null;
            occurredAt: string;
            expected: string;
            observed: string;
        };
        Report: {
            runId: string;
            sampleSize: number;
            comparisons: components["schemas"]["Comparison"][];
            cases: components["schemas"]["Case"][];
        };
        Receipt: {
            eventId: string;
        };
        ReservationChanged: {
            eventId: string;
            eventType: "ReservationChanged";
            schemaVersion: 1;
            producer: "pms";
            propertyId: string;
            sourceId: string;
            sourceVersion: number | null;
            occurredAt: string;
            data: {
                reservationId: string;
                reservationVersion: number;
                checkInAt: string;
                checkInDate: string;
                checkOutDate: string;
                status: "confirmed";
                observedAt?: string;
            };
        };
        ReservationCancelled: {
            eventId: string;
            eventType: "ReservationCancelled";
            schemaVersion: 1;
            producer: "pms";
            propertyId: string;
            sourceId: string;
            sourceVersion: number | null;
            occurredAt: string;
            data: {
                reservationId: string;
                reservationVersion: number;
                checkInAt: string;
                checkInDate: string;
                checkOutDate: string;
                status: "cancelled";
                observedAt?: string;
            };
        };
        AssignmentChanged: {
            eventId: string;
            eventType: "AssignmentChanged";
            schemaVersion: 1;
            producer: "pms";
            propertyId: string;
            sourceId: string;
            sourceVersion: number | null;
            occurredAt: string;
            data: {
                reservationId: string;
                reservationVersion: number;
                assignmentVersion: number;
                previousRoomId: string | null;
                roomId: string | null;
                checkInDate: string;
                checkOutDate: string;
                operationKey?: string;
                observedAt?: string;
            };
        };
        pmsEvent: components["schemas"]["ReservationChanged"] | components["schemas"]["ReservationCancelled"] | components["schemas"]["AssignmentChanged"];
        RoomConditionChanged: {
            eventId: string;
            eventType: "RoomConditionChanged";
            schemaVersion: 1;
            producer: "housekeeping";
            propertyId: string;
            sourceId: string;
            sourceVersion: number | null;
            occurredAt: string;
            data: {
                roomId: string;
                cleaned: boolean;
                inspected: boolean;
                outOfService: boolean;
                observedAt?: string;
            };
        };
        housekeepingEvent: components["schemas"]["RoomConditionChanged"];
        AccessGrantPrepared: {
            eventId: string;
            eventType: "AccessGrantPrepared";
            schemaVersion: 1;
            producer: "access";
            propertyId: string;
            sourceId: string;
            sourceVersion: number | null;
            occurredAt: string;
            data: {
                grantId: string;
                reservationId: string;
                roomId: string;
                assignmentVersion: number;
                operationKey?: string;
                observedAt?: string;
            };
        };
        AccessGrantRevoked: {
            eventId: string;
            eventType: "AccessGrantRevoked";
            schemaVersion: 1;
            producer: "access";
            propertyId: string;
            sourceId: string;
            sourceVersion: number | null;
            occurredAt: string;
            data: {
                grantId: string;
                reservationId: string;
                roomId: string;
                assignmentVersion: number;
                operationKey?: string;
                observedAt?: string;
            };
        };
        accessEvent: components["schemas"]["AccessGrantPrepared"] | components["schemas"]["AccessGrantRevoked"];
        GuestNoticeDispatched: {
            eventId: string;
            eventType: "GuestNoticeDispatched";
            schemaVersion: 1;
            producer: "messaging";
            propertyId: string;
            sourceId: string;
            sourceVersion: number | null;
            occurredAt: string;
            data: {
                noticeId: string;
                reservationId: string;
                roomId: string;
                assignmentVersion: number;
                operationKey: string;
                dispatchedAt: string;
                observedAt?: string;
            };
        };
        messagingEvent: components["schemas"]["GuestNoticeDispatched"];
    };
    responses: {
        Error400: {
            headers: {
                [name: string]: unknown;
            };
            content: {
                "application/json": components["schemas"]["Error"];
            };
        };
        Error401: {
            headers: {
                [name: string]: unknown;
            };
            content: {
                "application/json": components["schemas"]["Error"];
            };
        };
        Error403: {
            headers: {
                [name: string]: unknown;
            };
            content: {
                "application/json": components["schemas"]["Error"];
            };
        };
        Error404: {
            headers: {
                [name: string]: unknown;
            };
            content: {
                "application/json": components["schemas"]["Error"];
            };
        };
        Error409: {
            headers: {
                [name: string]: unknown;
            };
            content: {
                "application/json": components["schemas"]["Error"];
            };
        };
        Error429: {
            headers: {
                "Retry-After"?: string;
                [name: string]: unknown;
            };
            content: {
                "application/json": components["schemas"]["Error"];
            };
        };
        Error503: {
            headers: {
                [name: string]: unknown;
            };
            content: {
                "application/json": components["schemas"]["Error"];
            };
        };
    };
    parameters: never;
    requestBodies: never;
    headers: never;
    pathItems: never;
}
export type $defs = Record<string, never>;
export interface operations {
    U01: {
        parameters: {
            query?: {
                cursor?: string;
                limit?: number;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["PropertyPage"];
                };
            };
            400: components["responses"]["Error400"];
            401: components["responses"]["Error401"];
            403: components["responses"]["Error403"];
            404: components["responses"]["Error404"];
        };
    };
    U12: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                propertyId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["NotificationFeed"];
                };
            };
            400: components["responses"]["Error400"];
            401: components["responses"]["Error401"];
            403: components["responses"]["Error403"];
            404: components["responses"]["Error404"];
        };
    };
    U02: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                propertyId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Summary"];
                };
            };
            400: components["responses"]["Error400"];
            401: components["responses"]["Error401"];
            403: components["responses"]["Error403"];
            404: components["responses"]["Error404"];
        };
    };
    U03: {
        parameters: {
            query?: {
                cursor?: string;
                limit?: number;
                priority?: "normal" | "watch" | "urgent";
                readiness?: "ready" | "not-ready";
            };
            header?: never;
            path: {
                propertyId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ArrivalPage"];
                };
            };
            400: components["responses"]["Error400"];
            401: components["responses"]["Error401"];
            403: components["responses"]["Error403"];
            404: components["responses"]["Error404"];
        };
    };
    U04: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                propertyId: string;
                reservationId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Detail"];
                };
            };
            400: components["responses"]["Error400"];
            401: components["responses"]["Error401"];
            403: components["responses"]["Error403"];
            404: components["responses"]["Error404"];
        };
    };
    U05: {
        parameters: {
            query?: {
                cursor?: string;
                limit?: number;
            };
            header?: never;
            path: {
                propertyId: string;
                reservationId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["HistoryPage"];
                };
            };
            400: components["responses"]["Error400"];
            401: components["responses"]["Error401"];
            403: components["responses"]["Error403"];
            404: components["responses"]["Error404"];
        };
    };
    U06: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                propertyId: string;
                changeId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Change"];
                };
            };
            400: components["responses"]["Error400"];
            401: components["responses"]["Error401"];
            403: components["responses"]["Error403"];
            404: components["responses"]["Error404"];
        };
    };
    U07: {
        parameters: {
            query?: never;
            header: {
                "Idempotency-Key": string;
            };
            path: {
                propertyId: string;
                reservationId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            200: {
                headers: {
                    Location: string;
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Check"];
                };
            };
            201: {
                headers: {
                    Location: string;
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Check"];
                };
            };
            400: components["responses"]["Error400"];
            401: components["responses"]["Error401"];
            403: components["responses"]["Error403"];
            404: components["responses"]["Error404"];
        };
    };
    U08: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                propertyId: string;
                reservationId: string;
                checkId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Check"];
                };
            };
            400: components["responses"]["Error400"];
            401: components["responses"]["Error401"];
            403: components["responses"]["Error403"];
            404: components["responses"]["Error404"];
        };
    };
    U10: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                propertyId: string;
                changeId: string;
                proposalId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Approval"];
                };
            };
            400: components["responses"]["Error400"];
            401: components["responses"]["Error401"];
            403: components["responses"]["Error403"];
            404: components["responses"]["Error404"];
        };
    };
    U09: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                propertyId: string;
                changeId: string;
                proposalId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["Decision"];
            };
        };
        responses: {
            200: {
                headers: {
                    Location: string;
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Approval"];
                };
            };
            201: {
                headers: {
                    Location: string;
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Approval"];
                };
            };
            400: components["responses"]["Error400"];
            401: components["responses"]["Error401"];
            403: components["responses"]["Error403"];
            404: components["responses"]["Error404"];
            409: components["responses"]["Error409"];
            503: components["responses"]["Error503"];
        };
    };
    U11: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                runId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Report"];
                };
            };
            400: components["responses"]["Error400"];
            401: components["responses"]["Error401"];
            403: components["responses"]["Error403"];
            404: components["responses"]["Error404"];
        };
    };
    H01: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["pmsEvent"];
            };
        };
        responses: {
            202: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Receipt"];
                };
            };
            400: components["responses"]["Error400"];
            401: components["responses"]["Error401"];
            403: components["responses"]["Error403"];
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Error"];
                };
            };
            429: components["responses"]["Error429"];
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Error"];
                };
            };
        };
    };
    H02: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["housekeepingEvent"];
            };
        };
        responses: {
            202: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Receipt"];
                };
            };
            400: components["responses"]["Error400"];
            401: components["responses"]["Error401"];
            403: components["responses"]["Error403"];
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Error"];
                };
            };
            429: components["responses"]["Error429"];
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Error"];
                };
            };
        };
    };
    H03: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["accessEvent"];
            };
        };
        responses: {
            202: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Receipt"];
                };
            };
            400: components["responses"]["Error400"];
            401: components["responses"]["Error401"];
            403: components["responses"]["Error403"];
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Error"];
                };
            };
            429: components["responses"]["Error429"];
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Error"];
                };
            };
        };
    };
    H04: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["messagingEvent"];
            };
        };
        responses: {
            202: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Receipt"];
                };
            };
            400: components["responses"]["Error400"];
            401: components["responses"]["Error401"];
            403: components["responses"]["Error403"];
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Error"];
                };
            };
            429: components["responses"]["Error429"];
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Error"];
                };
            };
        };
    };
    B01Get: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                propertyId: string;
                checkId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Batch"];
                };
            };
            400: components["responses"]["Error400"];
            401: components["responses"]["Error401"];
            403: components["responses"]["Error403"];
            404: components["responses"]["Error404"];
        };
    };
    B01Put: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                propertyId: string;
                checkId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["BatchRequest"];
            };
        };
        responses: {
            200: {
                headers: {
                    Location: string;
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Batch"];
                };
            };
            201: {
                headers: {
                    Location: string;
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Batch"];
                };
            };
            400: components["responses"]["Error400"];
            401: components["responses"]["Error401"];
            403: components["responses"]["Error403"];
            404: components["responses"]["Error404"];
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Error"];
                };
            };
        };
    };
}
