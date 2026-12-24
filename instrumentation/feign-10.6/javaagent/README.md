# Feign instrumentation

For OpenFeign 10.6.0 and later, enable experimental HTTP client telemetry to include the
Feign method's path template on spans from an instrumented HTTP client.

```properties
otel.instrumentation.http.client.emit-experimental-telemetry=true
```

For example, calling `@RequestLine("GET /users/{id}?fields={fields}")` with `123` and `name`
produces a single HTTP client span named `GET /users/{id}`. Its `url.template` is `/users/{id}`,
and `url.full` follows the transport's usual URL capture and redaction rules.

The agent uses the method metadata available to `feign.Client.execute`. It matches the HTTP method
and URL through the path so that a decorator can call a different endpoint without inheriting the
template. Calls that differ only in query parameters share the same match. A transport that rewrites
the target may lose the template.
