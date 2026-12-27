# Feign Instrumentation

Supports OpenFeign 13.13 and later.

## Settings

| System property                                                | Type    | Default | Description                                                   |
| -------------------------------------------------------------- | ------- | ------- | ------------------------------------------------------------- |
| `otel.instrumentation.http.client.emit-experimental-telemetry` | Boolean | `false` | Set to `true` to add `url.template` and use it in span names. |
