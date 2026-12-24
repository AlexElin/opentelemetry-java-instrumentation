/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.instrumentation.api.incubator.semconv.http.internal;

import io.opentelemetry.context.Context;
import io.opentelemetry.context.ContextKey;
import io.opentelemetry.instrumentation.api.incubator.semconv.http.HttpClientExperimentalAttributesGetter;
import io.opentelemetry.instrumentation.api.incubator.semconv.http.HttpClientUrlTemplate;
import io.opentelemetry.instrumentation.api.incubator.semconv.http.HttpClientUrlTemplateCustomizer;
import io.opentelemetry.instrumentation.api.internal.InstrumenterContext;
import io.opentelemetry.instrumentation.api.internal.ServiceLoaderUtil;
import io.opentelemetry.instrumentation.api.semconv.http.HttpClientAttributesGetter;
import java.util.ArrayList;
import java.util.List;
import java.util.ServiceLoader;
import javax.annotation.Nullable;

/**
 * This class is internal and is hence not for public use. Its APIs are unstable and can change at
 * any time.
 */
public final class HttpClientUrlTemplateUtil {

  private static final ContextKey<RequestTemplate> REQUEST_TEMPLATE =
      ContextKey.named("opentelemetry-http-client-request-template");

  private static final List<HttpClientUrlTemplateCustomizer> customizers = new ArrayList<>();

  static {
    for (HttpClientUrlTemplateCustomizer customizer :
        ServiceLoaderUtil.load(
            HttpClientUrlTemplateCustomizer.class, HttpClientUrlTemplateUtil::loadCustomizers)) {
      customizers.add(customizer);
    }
  }

  private static List<HttpClientUrlTemplateCustomizer> loadCustomizers() {
    List<HttpClientUrlTemplateCustomizer> customizers = new ArrayList<>();
    // Android's R8 optimizer can replace discovery with direct instantiation when the service class
    // literal, its defining class loader, and iteration are in the same method.
    for (HttpClientUrlTemplateCustomizer customizer :
        ServiceLoader.load(
            HttpClientUrlTemplateCustomizer.class,
            HttpClientUrlTemplateCustomizer.class.getClassLoader())) {
      customizers.add(customizer);
    }
    return customizers;
  }

  /**
   * Bind a template to a specific HTTP request. A client decorator may make other HTTP calls before
   * forwarding the request to the transport.
   */
  public static Context withRequestTemplate(
      Context context, String method, String url, String template) {
    return context.with(REQUEST_TEMPLATE, new RequestTemplate(method, url, template));
  }

  @Nullable
  public static <REQUEST> String getUrlTemplate(
      Context context, REQUEST request, HttpClientAttributesGetter<REQUEST, ?> getter) {
    // first, try to get url template from context
    String urlTemplate = HttpClientUrlTemplate.get(context);
    if (urlTemplate == null) {
      RequestTemplate requestTemplate = context.get(REQUEST_TEMPLATE);
      if (requestTemplate != null && requestTemplate.matches(request, getter)) {
        urlTemplate = requestTemplate.template;
      }
    }
    if (urlTemplate == null && getter instanceof HttpClientExperimentalAttributesGetter) {
      HttpClientExperimentalAttributesGetter<REQUEST, ?> experimentalGetter =
          (HttpClientExperimentalAttributesGetter<REQUEST, ?>) getter;
      // next, try to get url template from getter
      urlTemplate = experimentalGetter.getUrlTemplate(request);
    }

    return customizeUrlTemplate(urlTemplate, request, getter);
  }

  @Nullable
  private static <REQUEST> String customizeUrlTemplate(
      @Nullable String urlTemplate,
      REQUEST request,
      HttpClientAttributesGetter<REQUEST, ?> getter) {
    if (customizers.isEmpty()) {
      return urlTemplate;
    }

    // we cache the computation in InstrumenterContext because url template is used by both
    // HttpSpanNameExtractor and HttpExperimentalAttributesExtractor
    return InstrumenterContext.computeIfAbsent(
        "url.template",
        unused -> {
          for (HttpClientUrlTemplateCustomizer customizer : customizers) {
            String result = customizer.customize(urlTemplate, request, getter);
            if (result != null) {
              return result;
            }
          }

          return urlTemplate;
        });
  }

  private HttpClientUrlTemplateUtil() {}

  private static final class RequestTemplate {
    private final String method;
    private final String target;
    private final String template;

    RequestTemplate(String method, String url, String template) {
      this.method = method;
      this.target = url.substring(0, targetEnd(url));
      this.template = template;
    }

    <REQUEST> boolean matches(REQUEST request, HttpClientAttributesGetter<REQUEST, ?> getter) {
      String url = getter.getUrlFull(request);
      return url != null
          && method.equals(getter.getHttpRequestMethod(request))
          && target.length() == targetEnd(url)
          && url.startsWith(target);
    }

    // Transports may re-encode query parameters. Keep query values out of the context.
    private static int targetEnd(String url) {
      for (int i = 0; i < url.length(); i++) {
        char c = url.charAt(i);
        if (c == '?' || c == '#') {
          return i;
        }
      }
      return url.length();
    }
  }
}
