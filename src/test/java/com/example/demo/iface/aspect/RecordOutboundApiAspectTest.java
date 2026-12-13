package com.example.demo.iface.aspect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.reflect.MethodSignature;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.example.demo.application.service.OutboundApiRecordApplicationService;
import com.example.demo.application.shared.outbound.context.ContextHolder;
import com.example.demo.application.shared.outbound.context.OutboundApiRequestInfo;
import com.example.demo.infra.annotation.ExternalApiClient;

@ExtendWith(MockitoExtension.class)
@DisplayName("RecordOutboundApiAspect AOP 切面單元測試")
class RecordOutboundApiAspectTest {

	@Mock
	private OutboundApiRecordApplicationService applicationService;

	@InjectMocks
	private RecordOutboundApiAspect aspect;

	@ExternalApiClient(system = "AuthService")
	static class DummyAuthClient {
		public String callApi(String param) {
			return "ok:" + param;
		}
	}

	@AfterEach
	void tearDown() {
		ContextHolder.clear();
	}

	/**
	 * Feature: AOP 攔截外部 API 正常呼叫流程
	 * Scenario: 標註 @ExternalApiClient 的目標方法正常執行完畢
	 * Given: 標註 @ExternalApiClient(system = "AuthService") 的目標類別與正常回傳的 ProceedingJoinPoint
	 * When: 執行 aspect.recordApi(joinPoint)
	 * Then: 依序呼叫 preExecutingOutboundApi、joinPoint.proceed()、afterExecutingOutboundApi，並於結束後清除 ContextHolder
	 */
	@Test
	@DisplayName("正常呼叫：完成前置紀錄、執行原方法、後置處理並清除 ThreadLocal Context")
	void recordApi_success_executesLifecycleAndClearsContext() throws Throwable {
		// Given
		DummyAuthClient target = new DummyAuthClient();
		Method method = DummyAuthClient.class.getMethod("callApi", String.class);
		Object[] args = new Object[] { "test" };

		ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);
		MethodSignature signature = mock(MethodSignature.class);
		when(joinPoint.getTarget()).thenReturn(target);
		when(joinPoint.getArgs()).thenReturn(args);
		when(joinPoint.getSignature()).thenReturn(signature);
		when(signature.getMethod()).thenReturn(method);
		when(applicationService.preExecutingOutboundApi("AuthService", target, method, args)).thenReturn(501L);
		when(joinPoint.proceed()).thenAnswer(inv -> {
			ContextHolder.setFeignContext(OutboundApiRequestInfo.builder().system("AuthService").build());
			return "response-ok";
		});

		// When
		Object result = aspect.recordApi(joinPoint);

		// Then
		assertThat(result).isEqualTo("response-ok");
		verify(applicationService).preExecutingOutboundApi("AuthService", target, method, args);
		verify(applicationService).afterExecutingOutboundApi(eq("AuthService"), eq("response-ok"), eq(501L), anyLong());
		verify(applicationService, never()).handleException(any(), any(), any(), any());
		assertThat(ContextHolder.getFeignContext()).isNull();
	}

	/**
	 * Feature: AOP 攔截外部 API 異常呼叫流程
	 * Scenario: 標註 @ExternalApiClient 的目標方法執行時拋出例外
	 * Given: joinPoint.proceed() 拋出 RuntimeException("Connection refused")
	 * When: 執行 aspect.recordApi(joinPoint)
	 * Then: 呼叫 handleException 記錄失敗、向上拋出原例外，並於 finally 清除 ContextHolder
	 */
	@Test
	@DisplayName("異常呼叫：捕捉例外呼叫 handleException、原例外向上拋出並清除 ThreadLocal Context")
	void recordApi_whenProceedThrows_handlesExceptionAndClearsContext() throws Throwable {
		// Given
		DummyAuthClient target = new DummyAuthClient();
		Method method = DummyAuthClient.class.getMethod("callApi", String.class);
		Object[] args = new Object[] { "test" };

		ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);
		MethodSignature signature = mock(MethodSignature.class);
		when(joinPoint.getTarget()).thenReturn(target);
		when(joinPoint.getArgs()).thenReturn(args);
		when(joinPoint.getSignature()).thenReturn(signature);
		when(signature.getMethod()).thenReturn(method);
		when(applicationService.preExecutingOutboundApi("AuthService", target, method, args)).thenReturn(502L);
		when(joinPoint.proceed()).thenAnswer(inv -> {
			ContextHolder.setFeignContext(OutboundApiRequestInfo.builder().system("AuthService").build());
			throw new RuntimeException("Connection refused");
		});

		// When & Then
		assertThatThrownBy(() -> aspect.recordApi(joinPoint))
				.isInstanceOf(RuntimeException.class)
				.hasMessage("Connection refused");

		verify(applicationService).handleException(eq("AuthService"), eq(502L), eq("Connection refused"), anyLong());
		verify(applicationService, never()).afterExecutingOutboundApi(any(), any(), any(), any());
		assertThat(ContextHolder.getFeignContext()).isNull();
	}
}
