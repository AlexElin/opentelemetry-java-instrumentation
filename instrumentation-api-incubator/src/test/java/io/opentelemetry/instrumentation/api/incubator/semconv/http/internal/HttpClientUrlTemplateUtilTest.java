/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.instrumentation.api.incubator.semconv.http.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import io.opentelemetry.context.Context;
import io.opentelemetry.instrumentation.api.incubator.semconv.http.HttpClientExperimentalAttributesGetter;
import io.opentelemetry.instrumentation.api.incubator.semconv.http.HttpClientUrlTemplate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class HttpClientUrlTemplateUtilTest {
  private static final Context context =
      HttpClientUrlTemplateUtil.withRequestTemplate(
          Context.root(), "GET", "https://example.com/users/42?q=a%20b", "/users/{id}");

  @Mock HttpClientExperimentalAttributesGetter<String, String> getter;

  @Test
  void matchesReencodedQuery() {
    when(getter.getHttpRequestMethod("request")).thenReturn("GET");
    when(getter.getUrlFull("request")).thenReturn("https://example.com/users/42?q=a+b");

    assertThat(HttpClientUrlTemplateUtil.getUrlTemplate(context, "request", getter))
        .isEqualTo("/users/{id}");
  }

  @ParameterizedTest
  @CsvSource({
    "GET, https://other.example.com/users/42",
    "GET, https://example.com/users/420",
    "POST, https://example.com/users/42"
  })
  void fallsBackToTransportTemplateForOtherRequests(String method, String url) {
    when(getter.getHttpRequestMethod("request")).thenReturn(method);
    when(getter.getUrlFull("request")).thenReturn(url);
    when(getter.getUrlTemplate("request")).thenReturn("/users/{userId}");

    assertThat(HttpClientUrlTemplateUtil.getUrlTemplate(context, "request", getter))
        .isEqualTo("/users/{userId}");
  }

  @Test
  void respectsExplicitTemplate() {
    Context explicit = HttpClientUrlTemplate.with(context, "/users/{userId}");

    assertThat(HttpClientUrlTemplateUtil.getUrlTemplate(explicit, "request", getter))
        .isEqualTo("/users/{userId}");
  }
}
