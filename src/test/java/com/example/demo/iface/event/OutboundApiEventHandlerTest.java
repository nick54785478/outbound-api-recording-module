package com.example.demo.iface.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.example.demo.application.service.OutboundApiRecordApplicationService;
import com.example.demo.application.shared.command.RecordFailedOutboundApiCommand;
import com.example.demo.application.shared.command.RecordSuccessOutboundApiCommand;
import com.example.demo.application.shared.event.OutboundApiFailedEvent;
import com.example.demo.application.shared.event.OutboundApiFailedEvent.OutboundApiFailedEventData;
import com.example.demo.application.shared.event.OutboundApiSucceededEvent;
import com.example.demo.application.shared.event.OutboundApiSucceededEvent.OutboundApiSucceededEventData;

@ExtendWith(MockitoExtension.class)
@DisplayName("OutboundApiEventHandler 單元測試")
class OutboundApiEventHandlerTest {

	@Mock
	private OutboundApiRecordApplicationService applicationService;

	@InjectMocks
	private OutboundApiEventHandler eventHandler;

	/**
	 * Feature: 外部 API 成功領域事件監聽處理
	 * Scenario: 接收到 OutboundApiSucceededEvent 時轉換為 Command 並交由應用服務統一調度
	 * Given: 包含 savedId、apiPath、httpMethod、responseBody 與 durationMs 的 OutboundApiSucceededEvent
	 * When: 觸發 eventHandler.onSucceeded
	 * Then: 呼叫 applicationService.handleOutboundApiSucceeded 並帶入完整欄位之 RecordSuccessOutboundApiCommand
	 */
	@Test
	@DisplayName("成功事件監聽：轉換為 RecordSuccessOutboundApiCommand 並委派 ApplicationService")
	void onSucceeded_delegatesToApplicationService() {
		// Given
		OutboundApiSucceededEvent event = new OutboundApiSucceededEvent(
				"evt-1",
				"agg-1",
				"AuthService",
				new OutboundApiSucceededEventData(101L, "http://localhost:8088/api/v1/login", "POST", "{\"token\":\"ok\"}", 95L)
		);

		// When
		eventHandler.onSucceeded(event);

		// Then
		ArgumentCaptor<RecordSuccessOutboundApiCommand> captor = ArgumentCaptor.forClass(RecordSuccessOutboundApiCommand.class);
		verify(applicationService).handleOutboundApiSucceeded(eq("AuthService"), captor.capture());

		RecordSuccessOutboundApiCommand cmd = captor.getValue();
		assertThat(cmd.savedId()).isEqualTo(101L);
		assertThat(cmd.apiPath()).isEqualTo("http://localhost:8088/api/v1/login");
		assertThat(cmd.httpMethod()).isEqualTo("POST");
		assertThat(cmd.responseBody()).isEqualTo("{\"token\":\"ok\"}");
		assertThat(cmd.durationMs()).isEqualTo(95L);
	}

	/**
	 * Feature: 外部 API 失敗領域事件監聽處理
	 * Scenario: 接收到 OutboundApiFailedEvent 時轉換為 Command 並交由應用服務統一調度
	 * Given: 包含 savedId、apiPath、errorMessage 與 durationMs 的 OutboundApiFailedEvent
	 * When: 觸發 eventHandler.handleFailed
	 * Then: 呼叫 applicationService.handleOutboundApiFailed 並帶入完整欄位之 RecordFailedOutboundApiCommand
	 */
	@Test
	@DisplayName("失敗事件監聽：轉換為 RecordFailedOutboundApiCommand 並委派 ApplicationService")
	void handleFailed_delegatesToApplicationService() {
		// Given
		OutboundApiFailedEvent event = new OutboundApiFailedEvent(
				"evt-2",
				"agg-2",
				"AuthService",
				new OutboundApiFailedEventData(102L, "http://localhost:8088/api/v1/login", "HTTP 503", null, "POST", 500L)
		);

		// When
		eventHandler.handleFailed(event);

		// Then
		ArgumentCaptor<RecordFailedOutboundApiCommand> captor = ArgumentCaptor.forClass(RecordFailedOutboundApiCommand.class);
		verify(applicationService).handleOutboundApiFailed(eq("AuthService"), captor.capture());

		RecordFailedOutboundApiCommand cmd = captor.getValue();
		assertThat(cmd.savedId()).isEqualTo(102L);
		assertThat(cmd.errorMessage()).isEqualTo("HTTP 503");
		assertThat(cmd.durationMs()).isEqualTo(500L);
	}
}
