export interface paths {
    "/api/v1/properties/{propertyId}/reservations": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["S01"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/properties/{propertyId}/reservations/{reservationId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["S02"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/properties/{propertyId}/available-rooms": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["S03"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/properties/{propertyId}/reservations/{reservationId}/assignment-changes/{operationKey}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["B02Get"];
        put: operations["B02Put"];
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/properties/{propertyId}/reservations/{reservationId}/assignment-changes/{operationKey}/retry-attempts/{attemptNo}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put: operations["B02Retry"];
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
        };
        S01Response: {
            sourceVersion: number | null;
            observedAt: string;
            snapshotId: string;
            items: {
                id: string;
                status: "confirmed" | "cancelled";
                reservationVersion: number;
                checkInAt: string;
                checkOutDate: string;
                requiredRoomGrade: string;
            }[];
            nextCursor: string | null;
        };
        S02Response: {
            sourceVersion: number | null;
            observedAt: string;
            id: string;
            status: "confirmed" | "cancelled";
            reservationVersion: number;
            checkInAt: string;
            checkOutDate: string;
            requiredRoomGrade: string;
            assignmentVersion: number;
            assignments: {
                roomId: string;
                startsOn: string;
                endsOn: string;
            }[];
            overlaps: {
                roomId: string;
                startsOn: string;
                endsOn: string;
            }[];
        };
        S03Response: {
            sourceVersion: number | null;
            observedAt: string;
            snapshotId: string;
            items: {
                roomId: string;
                grade: string;
            }[];
            nextCursor: string | null;
        };
        B02Request: {
            expectedReservationVersion: number;
            proposalId: string;
            roomId: string;
            checkInDate: string;
            checkOutDate: string;
        };
        B02Status: {
            id: string;
            lastAttemptNo: number;
            updatedAt: string;
            status: "pending";
        } | {
            id: string;
            lastAttemptNo: number;
            updatedAt: string;
            status: "succeeded";
            roomId: string;
            reservationVersion: number;
            assignmentVersion: number;
        } | {
            id: string;
            lastAttemptNo: number;
            updatedAt: string;
            status: "failed";
            reasonCode: string;
            retryable: boolean;
        };
    };
    responses: {
        BadRequest: {
            headers: {
                [name: string]: unknown;
            };
            content: {
                "application/json": components["schemas"]["Error"];
            };
        };
        Unauthorized: {
            headers: {
                [name: string]: unknown;
            };
            content: {
                "application/json": components["schemas"]["Error"];
            };
        };
        Forbidden: {
            headers: {
                [name: string]: unknown;
            };
            content: {
                "application/json": components["schemas"]["Error"];
            };
        };
        Missing: {
            headers: {
                [name: string]: unknown;
            };
            content: {
                "application/json": components["schemas"]["Error"];
            };
        };
        Unavailable: {
            headers: {
                [name: string]: unknown;
            };
            content: {
                "application/json": components["schemas"]["Error"];
            };
        };
        Conflict: {
            headers: {
                [name: string]: unknown;
            };
            content: {
                "application/json": components["schemas"]["Error"];
            };
        };
        Expired: {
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
    S01: {
        parameters: {
            query: {
                arrivalDate: string;
                cursor?: string;
                limit?: number;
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
                    "application/json": components["schemas"]["S01Response"];
                };
            };
            400: components["responses"]["BadRequest"];
            401: components["responses"]["Unauthorized"];
            403: components["responses"]["Forbidden"];
            404: components["responses"]["Missing"];
            409: components["responses"]["Expired"];
            503: components["responses"]["Unavailable"];
        };
    };
    S02: {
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
                    "application/json": components["schemas"]["S02Response"];
                };
            };
            400: components["responses"]["BadRequest"];
            401: components["responses"]["Unauthorized"];
            403: components["responses"]["Forbidden"];
            404: components["responses"]["Missing"];
            503: components["responses"]["Unavailable"];
        };
    };
    S03: {
        parameters: {
            query: {
                grade: string;
                checkInDate: string;
                checkOutDate: string;
                cursor?: string;
                limit?: number;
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
                    "application/json": components["schemas"]["S03Response"];
                };
            };
            400: components["responses"]["BadRequest"];
            401: components["responses"]["Unauthorized"];
            403: components["responses"]["Forbidden"];
            404: components["responses"]["Missing"];
            409: components["responses"]["Expired"];
            503: components["responses"]["Unavailable"];
        };
    };
    B02Get: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                propertyId: string;
                reservationId: string;
                operationKey: string;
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
                    "application/json": components["schemas"]["B02Status"];
                };
            };
            400: components["responses"]["BadRequest"];
            401: components["responses"]["Unauthorized"];
            403: components["responses"]["Forbidden"];
            404: components["responses"]["Missing"];
            503: components["responses"]["Unavailable"];
        };
    };
    B02Put: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                propertyId: string;
                reservationId: string;
                operationKey: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["B02Request"];
            };
        };
        responses: {
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["B02Status"];
                };
            };
            201: {
                headers: {
                    Location: string;
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["B02Status"];
                };
            };
            400: components["responses"]["BadRequest"];
            401: components["responses"]["Unauthorized"];
            403: components["responses"]["Forbidden"];
            404: components["responses"]["Missing"];
            409: components["responses"]["Conflict"];
            503: components["responses"]["Unavailable"];
        };
    };
    B02Retry: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                propertyId: string;
                reservationId: string;
                operationKey: string;
                attemptNo: number;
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
                    "application/json": components["schemas"]["B02Status"];
                };
            };
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["B02Status"];
                };
            };
            400: components["responses"]["BadRequest"];
            401: components["responses"]["Unauthorized"];
            403: components["responses"]["Forbidden"];
            404: components["responses"]["Missing"];
            409: components["responses"]["Conflict"];
            503: components["responses"]["Unavailable"];
        };
    };
}
