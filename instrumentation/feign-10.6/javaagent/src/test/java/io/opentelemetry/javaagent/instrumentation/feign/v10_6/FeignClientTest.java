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
import java.net.URI;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FeignClientTest {
  private static final String APACHE = "io.opentelemetry.apache-httpclient-5.0";
  private static final String URL_CONNECTION = "io.opentelemetry.http-url-connection";
  private static final String OKHTTP = "io.opentelemetry.okhttp-3.0";
  private static final String HOST = "127.0.0.1";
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

  @Test
  void okHttp() {
    checkTemplate(Feign.builder().client(new OkHttpClient()), OKHTTP);
  }

  private static void checkTemplate(Feign.Builder builder, String scope) {
    Users users = builder.target(Users.class, baseUrl());
    users.get(123, "name");

    testing.waitAndAssertTraces(trace ->
        trace.hasSpansSatisfyingExactly(
            span -> assertGet(span, scope, "/users/123?fields=name", "/users/{id}").hasNoParent()));
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void requestWithoutMethodMetadata(boolean includeTemplate) throws IOException {
    sendPlainRequest(includeTemplate ? new RequestTemplate() : null);

    testing.waitAndAssertTraces(trace ->
        trace.hasSpansSatisfyingExactly(
            span -> assertGet(span, OKHTTP, "/users/42?fields=email", null).hasNoParent()));
  }

  @Test
  void unrelatedRequestInsideDecorator() {
    Client decorator =
        new Client() {
          private final Client delegate = new OkHttpClient();

          @Override
          public Response execute(Request request, Request.Options options) throws IOException {
            URI.create(baseUrl() + "/other").toURL().openStream().close();
            // Some decorators rebuild the request without the original Feign metadata.
            Request forwarded =
                Request.create(
                    request.httpMethod(),
                    request.url(),
                    request.headers(),
                    Request.Body.empty(),
                    null);
            return delegate.execute(forwarded, options);
          }
        };
    Users users = Feign.builder().client(decorator).target(Users.class, baseUrl());
    testing.runWithSpan("parent", () -> users.get(123, "name"));

    testing.waitAndAssertTraces(trace ->
        trace.hasSpansSatisfyingExactly(
            span -> span.hasName("parent").hasNoParent(),
            span -> assertGet(span, URL_CONNECTION, "/other", null).hasParent(trace.getSpan(0)),
            span ->
                assertGet(span, OKHTTP, "/users/123?fields=name", "/users/{id}")
                    .hasParent(trace.getSpan(0))));
  }

  @Test
  void restoresContextAfterFailedAndSuccessfulAttempts() throws IOException {
    Client decorator =
        new Client() {
          private final Client delegate = new OkHttpClient();
          private boolean first = true;

          @Override
          public Response execute(Request request, Request.Options options) throws IOException {
            Response response = delegate.execute(request, options);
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
          users.get(42, "email");
          // Use the same target to detect a leaked template after either attempt.
          sendPlainRequest(null);
        });

    testing.waitAndAssertTraces(trace ->
        trace.hasSpansSatisfyingExactly(
            span -> span.hasName("parent").hasNoParent(),
            span ->
                assertGet(span, OKHTTP, "/users/42?fields=email", "/users/{id}")
                    .hasParent(trace.getSpan(0)),
            span ->
                assertGet(span, OKHTTP, "/users/42?fields=email", "/users/{id}")
                    .hasParent(trace.getSpan(0)),
            span ->
                assertGet(span, OKHTTP, "/users/42?fields=email", null)
                    .hasParent(trace.getSpan(0))));
  }

  private static void sendPlainRequest(RequestTemplate template) throws IOException {
    Request request =
        Request.create(
            Request.HttpMethod.GET,
            baseUrl() + "/users/42?fields=email",
            emptyMap(),
            Request.Body.empty(),
            template);
    try (Response response = new OkHttpClient().execute(request, new Request.Options())) {
      assertThat(response.status()).isEqualTo(204);
    }
  }

  private static SpanDataAssert assertGet(
      SpanDataAssert span, String scope, String path, String template) {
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
            equalTo(URL_FULL, baseUrl() + path),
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
