// Trace ID of the last failed API call (W3C traceparent from TraceContextFilter). The error
// dialog shows it, so that a user can quote it and support can find the matching log lines.
let lastFailedTraceId: string | undefined

/** Extracts the trace ID from a traceparent value: 00-<trace-id>-<span-id>-<flags>. */
export function traceIdFromHeader(traceparent: string | undefined): string | undefined {
    const match = /^00-([0-9a-f]{32})-[0-9a-f]{16}-[0-9a-f]{2}$/.exec(traceparent ?? '')
    return match ? match[1] : undefined
}

export function rememberFailedTraceId(traceId: string | undefined): void {
    lastFailedTraceId = traceId
}

export function lastTraceId(): string | undefined {
    return lastFailedTraceId
}
