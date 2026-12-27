# Feign Instrumentation

Supports OpenFeign 13.13 and later.

## Settings

| System property                                                                         | Type    | Default | Description                                                   |
| --------------------------------------------------------------------------------------- | ------- | ------- | ------------------------------------------------------------- |
| [`otel.instrumentation.http.client.emit-experimental-telemetry`][http-client-telemetry] | Boolean | `false` | Set to `true` to add `url.template` and use it in span names. |

[http-client-telemetry]: https://github.com/open-telemetry/opentelemetry-java-instrumentation/blob/2fed75c887f436783abbd9a6a3e50861dbd60719/instrumentation-docs/src/main/resources/shared-config-definitions.yaml#L67-L72
