/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.javaagent.instrumentation.feign.v13_13;

import static java.util.Collections.singletonList;

import com.google.auto.service.AutoService;
import io.opentelemetry.javaagent.extension.instrumentation.InstrumentationModule;
import io.opentelemetry.javaagent.extension.instrumentation.TypeInstrumentation;
import java.util.List;

@AutoService(InstrumentationModule.class)
public class FeignInstrumentationModule extends InstrumentationModule {

  public FeignInstrumentationModule() {
    super("feign-13.13", "feign");
  }

  @Override
  public List<TypeInstrumentation> typeInstrumentations() {
    return singletonList(new FeignClientInstrumentation());
  }
}
