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
    versions.set("[10.6.0,)")
    assertInverse.set(true)
  }
}

dependencies {
  library("io.github.openfeign:feign-core:10.6.0")

  testLibrary("io.github.openfeign:feign-hc5:10.6.0")
  testLibrary("io.github.openfeign:feign-okhttp:10.6.0")
  // Feign 10.6 depends on HttpClient 5.0-beta5, before the first supported release.
  testImplementation("org.apache.httpcomponents.client5:httpclient5:5.2.3")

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
