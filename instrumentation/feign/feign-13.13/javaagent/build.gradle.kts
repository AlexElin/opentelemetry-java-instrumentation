import io.opentelemetry.instrumentation.gradle.executions
import io.opentelemetry.instrumentation.gradle.telemetryConfig

plugins {
  id("otel.javaagent-instrumentation")
  id("otel.nullaway-conventions")
}

muzzle {
  pass {
    group.set("io.github.openfeign")
    module.set("feign-core")
    versions.set("[13.13,)")
    assertInverse.set(true)
  }
}

val feignVersion = "13.13"

dependencies {
  library("io.github.openfeign:feign-core:$feignVersion")

  testLibrary("io.github.openfeign:feign-hc5:$feignVersion")
  testLibrary("io.github.openfeign:feign-okhttp:$feignVersion")

  testInstrumentation(project(":instrumentation:apache-httpclient:apache-httpclient-5.0:javaagent"))
  testInstrumentation(project(":instrumentation:http-url-connection:javaagent"))
  testInstrumentation(project(":instrumentation:okhttp:okhttp-3.0:javaagent"))
}

testing.executions {
  suite("test") {
    execution("Experimental") {
      telemetryConfig("otel.instrumentation.http.client.emit-experimental-telemetry", "true")
    }
  }
}
