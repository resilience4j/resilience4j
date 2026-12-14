/*
 * Copyright 2026 Darshan J
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *        http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.resilience4j.spring6.circuitbreaker.configure;

import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.spring6.fallback.FallbackDecorators;
import io.github.resilience4j.spring6.fallback.FallbackExecutor;
import io.github.resilience4j.spring6.spelresolver.SpelResolver;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.reflect.MethodSignature;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;

import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

class CircuitBreakerInheritedAnnotationTest {

    @ParameterizedTest
    @ValueSource(classes = {Greeting.class, Parent.class})
    void shouldPreferSuperclassAnnotationToBoundInterfaceAnnotation(Class<?> declaringClass)
        throws Throwable {
        GreetingService target = new GreetingService();
        CircuitBreakerRegistry registry = CircuitBreakerRegistry.ofDefaults();
        ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);
        MethodSignature signature = mock(MethodSignature.class);
        given(joinPoint.getSignature()).willReturn(signature);
        given(signature.getMethod()).willReturn(declaringClass.getMethod("greet", String.class));
        given(joinPoint.getTarget()).willReturn(target);
        given(joinPoint.getThis()).willReturn(target);
        given(joinPoint.getArgs()).willReturn(new Object[]{""});
        given(joinPoint.proceed()).willThrow(new IllegalStateException("empty name"));
        CircuitBreaker boundAnnotation = Greeting.class.getMethod("greet", String.class)
            .getAnnotation(CircuitBreaker.class);

        Object result = createAspect(registry).circuitBreakerAroundAdvice(joinPoint, boundAnnotation);

        assertThat(result).isEqualTo("parent fallback");
        assertThat(registry.find("parent")).isPresent();
        assertThat(registry.find("interface")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldUseAnnotationFromInvokedSuperclassMethod(boolean proxyTargetClass) {
        CircuitBreakerRegistry registry = CircuitBreakerRegistry.ofDefaults();
        Greeting service = createProxy(new GreetingService(), proxyTargetClass, registry);

        assertThat(service.greet("name")).isEqualTo("parent: name");
        assertThat(service.greet("")).isEqualTo("parent fallback");
        assertThat(registry.find("parent")).isPresent();
        assertThat(registry.find("interface")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldUseAnnotationFromOverridingMethod(boolean proxyTargetClass) {
        CircuitBreakerRegistry registry = CircuitBreakerRegistry.ofDefaults();
        Greeting service = createProxy(new OverridingGreetingService(), proxyTargetClass, registry);

        assertThat(service.greet("")).isEqualTo("override fallback");
        assertThat(registry.find("override")).isPresent();
        assertThat(registry.find("parent")).isEmpty();
        assertThat(registry.find("interface")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepAnnotationOnInterfaceDefaultMethod(boolean proxyTargetClass) {
        CircuitBreakerRegistry registry = CircuitBreakerRegistry.ofDefaults();
        Greeting service = createProxy(new DefaultGreetingService(), proxyTargetClass, registry);

        assertThat(service.greet("name")).isEqualTo("interface: name");
        assertThat(service.greet("")).isEqualTo("interface fallback");
        assertThat(registry.find("interface")).isPresent();
    }

    private Greeting createProxy(Greeting target, boolean proxyTargetClass,
        CircuitBreakerRegistry registry) {
        AspectJProxyFactory factory = new AspectJProxyFactory(target);
        factory.setProxyTargetClass(proxyTargetClass);
        factory.addAspect(createAspect(registry));
        return (Greeting) factory.getProxy();
    }

    private CircuitBreakerAspect createAspect(CircuitBreakerRegistry registry) {
        SpelResolver resolver = (method, arguments, expression) -> expression;
        return new CircuitBreakerAspect(
            new CircuitBreakerConfigurationProperties(), registry, null,
            new FallbackExecutor(resolver, new FallbackDecorators(Collections.emptyList())),
            resolver);
    }

    public interface Greeting {
        @CircuitBreaker(name = "interface", fallbackMethod = "interfaceFallback")
        default String greet(String name) {
            if (name.isEmpty()) {
                throw new IllegalStateException("empty name");
            }
            return "interface: " + name;
        }
    }

    public static class Parent {
        @CircuitBreaker(name = "parent", fallbackMethod = "parentFallback")
        public String greet(String name) {
            if (name.isEmpty()) {
                throw new IllegalStateException("empty name");
            }
            return "parent: " + name;
        }
    }

    public static class GreetingService extends Parent implements Greeting {
        public String parentFallback(String name, Throwable error) {
            return "parent fallback";
        }

        public String interfaceFallback(String name, Throwable error) {
            return "interface fallback";
        }
    }

    public static class OverridingGreetingService extends GreetingService {
        @Override
        @CircuitBreaker(name = "override", fallbackMethod = "overrideFallback")
        public String greet(String name) {
            return super.greet(name);
        }

        public String overrideFallback(String name, Throwable error) {
            return "override fallback";
        }
    }

    public static class DefaultGreetingService implements Greeting {
        public String interfaceFallback(String name, Throwable error) {
            return "interface fallback";
        }
    }
}
