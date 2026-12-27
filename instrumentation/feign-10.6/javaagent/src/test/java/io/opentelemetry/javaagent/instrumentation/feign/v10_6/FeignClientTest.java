/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.javaagent.instrumentation.feign.v10_6;

import static io.opentelemetry.api.trace.SpanKind.CLIENT;
import static io.opentelemetry.instrumentation.testing.util.TestServerServiceMapping.expectedMappedServiceName;
import static io.opentelemetry.sdk.testing.assertj.OpenTelemetryAssertions.equalTo;
import static io.opentelemetry.semconv.HttpAttributes.HTTP_REQUEST_METHOD;
import static io.opentelemetry.semconv.HttpAttributes.HTTP_RESPONSE_STATUS_CODE;
import static io.opentelemetry.semconv.NetworkAttributes.NETWORK_PEER_ADDRESS;
import static io.opentelemetry.semconv.NetworkAttributes.NETWORK_PEER_PORT;
import static io.opentelemetry.semconv.NetworkAttributes.NETWORK_PROTOCOL_VERSION;
import static io.opentelemetry.semconv.ServerAttributes.SERVER_ADDRESS;
import static io.opentelemetry.semconv.ServerAttributes.SERVER_PORT;
import static io.opentelemetry.semconv.UrlAttributes.URL_FULL;
import static io.opentelemetry.semconv.incubating.ServerIncubatingAttributes.SERVER_SERVICE_NAME;
import static io.opentelemetry.semconv.incubating.UrlIncubatingAttributes.URL_TEMPLATE;
import static java.util.Collections.emptyMap;
import static org.assertj.core.api.Assertions.assertThat;

import feign.Client;
import feign.Feign;
import feign.Param;
import feign.Request;
import feign.RequestLine;
import feign.RequestTemplate;
import feign.Response;
import feign.hc5.ApacheHttp5Client;
import feign.okhttp.OkHttpClient;
import io.opentelemetry.instrumentation.testing.junit.AgentInstrumentationExtension;
import io.opentelemetry.instrumentation.testing.junit.InstrumentationExtension;
import io.opentelemetry.sdk.testing.assertj.SpanDataAssert;
import io.opentelemetry.testing.internal.armeria.common.HttpResponse;
import io.opentelemetry.testing.internal.armeria.common.HttpStatus;
import io.opentelemetry.testing.internal.armeria.server.ServerBuilder;
import io.opentelemetry.testing.internal.armeria.testing.junit5.server.ServerExtension;
import java.io.IOException;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

class FeignClientTest {
  private static final String APACHE = "io.opentelemetry.apache-httpclient-5.0";
  private static final String URL_CONNECTION = "io.opentelemetry.http-url-connection";
  private static final String OKHTTP = "io.opentelemetry.okhttp-3.0";
  private static final String HOST = "127.0.0.1";
  private static final String PATH = "/users/123?fields=name";
  private static final boolean EXPERIMENTAL =
      Boolean.getBoolean("otel.instrumentation.http.client.emit-experimental-telemetry");

  @RegisterExtension
  static final InstrumentationExtension testing =
      AgentInstrumentationExtension.builder()
          .allowAdditionalSpanScopes(APACHE, URL_CONNECTION, OKHTTP)
          .build();

  @RegisterExtension
  static final ServerExtension server =
      new ServerExtension() {
        @Override
        protected void configure(ServerBuilder sb) {
          sb.serviceUnder("/", (ctx, req) -> HttpResponse.of(HttpStatus.NO_CONTENT));
        }
      };

  @Test
  void defaultClient() {
    checkTemplate(Feign.builder(), URL_CONNECTION);
  }

  @Test
  void apacheHttpClient() throws IOException {
    try (CloseableHttpClient client = HttpClients.createDefault()) {
      checkTemplate(Feign.builder().client(new ApacheHttp5Client(client)), APACHE);
    }
  }

  private static void checkTemplate(Feign.Builder builder, String scope) {
    builder.target(Users.class, baseUrl()).get(123, "name");

    testing.waitAndAssertTraces(trace ->
        trace.hasSpansSatisfyingExactly(
            span -> assertGet(span, scope, "/users/{id}").hasNoParent()));
  }

  @Test
  void okHttpRestoresContextAfterRetry() throws IOException {
    Client client = new OkHttpClient();
    Client decorator =
        new Client() {
          private boolean first = true;

          @Override
          public Response execute(Request request, Request.Options options) throws IOException {
            Response response = client.execute(request, options);
            if (first) {
              first = false;
              response.close();
              throw new IOException("retry");
            }
            return response;
          }
        };
    Users users = Feign.builder().client(decorator).target(Users.class, baseUrl());

    testing.runWithSpan(
        "parent",
        () -> {
          users.get(123, "name");
          // A request without method metadata must not inherit the template from either attempt.
          Request plain =
              Request.create(
                  Request.HttpMethod.GET,
                  baseUrl() + PATH,
                  emptyMap(),
                  Request.Body.empty(),
                  new RequestTemplate());
          try (Response response = client.execute(plain, new Request.Options())) {
            assertThat(response.status()).isEqualTo(204);
          }
        });

    testing.waitAndAssertTraces(trace ->
        trace.hasSpansSatisfyingExactly(
            span -> span.hasName("parent").hasNoParent(),
            span -> assertGet(span, OKHTTP, "/users/{id}").hasParent(trace.getSpan(0)),
            span -> assertGet(span, OKHTTP, "/users/{id}").hasParent(trace.getSpan(0)),
            span -> assertGet(span, OKHTTP, null).hasParent(trace.getSpan(0))));
  }

  private static SpanDataAssert assertGet(SpanDataAssert span, String scope, String template) {
    boolean hasPeer = scope.equals(OKHTTP);
    return span.hasKind(CLIENT)
        .satisfies(spanData ->
            assertThat(spanData.getInstrumentationScopeInfo().getName()).isEqualTo(scope))
        .hasName(EXPERIMENTAL && template != null ? "GET " + template : "GET")
        .hasAttributesSatisfyingExactly(
            equalTo(HTTP_REQUEST_METHOD, "GET"),
            equalTo(HTTP_RESPONSE_STATUS_CODE, 204),
            equalTo(NETWORK_PROTOCOL_VERSION, "1.1"),
            equalTo(NETWORK_PEER_ADDRESS, hasPeer ? HOST : null),
            equalTo(NETWORK_PEER_PORT, hasPeer ? (long) server.httpPort() : null),
            equalTo(SERVER_ADDRESS, HOST),
            equalTo(SERVER_PORT, server.httpPort()),
            equalTo(SERVER_SERVICE_NAME, expectedMappedServiceName()),
            equalTo(URL_FULL, baseUrl() + PATH),
            equalTo(URL_TEMPLATE, EXPERIMENTAL ? template : null));
  }

  private static String baseUrl() {
    return "http://" + HOST + ":" + server.httpPort();
  }

  interface Users {
    @RequestLine("GET /users/{id}?fields={fields}")
    void get(@Param("id") int id, @Param("fields") String fields);
  }
}
