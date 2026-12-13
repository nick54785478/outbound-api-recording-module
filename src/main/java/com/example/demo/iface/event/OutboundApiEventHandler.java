package com.example.demo.iface.event;

import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import com.example.demo.application.service.OutboundApiRecordApplicationService;
import com.example.demo.application.shared.command.RecordFailedOutboundApiCommand;
import com.example.demo.application.shared.command.RecordSuccessOutboundApiCommand;
import com.example.demo.application.shared.event.OutboundApiFailedEvent;
import com.example.demo.application.shared.event.OutboundApiFailedEvent.OutboundApiFailedEventData;
import com.example.demo.application.shared.event.OutboundApiSucceededEvent;
import com.example.demo.application.shared.event.OutboundApiSucceededEvent.OutboundApiSucceededEventData;

import lombok.extern.slf4j.Slf4j;

/**
 * Outbound API Domain Event Handler（Inbound Adapter）
 *
 * <p>
 * 此類別為 Event Driven Architecture（EDA）中的事件監聽器，專責監聽「外部 API 呼叫結果」相關的 Domain Event，
 * 並將事件轉換為 Command 交由 {@link OutboundApiRecordApplicationService} 統一調度對應的回應處理策略，
 * 避免表現/事件層直接依賴應用層內部的策略路由工廠。
 * </p>
 */
@Slf4j
@Component
public class OutboundApiEventHandler {

	private final OutboundApiRecordApplicationService applicationService;

	public OutboundApiEventHandler(OutboundApiRecordApplicationService applicationService) {
		this.applicationService = applicationService;
	}

	/**
	 * 處理外部 API 呼叫「成功完成」事件
	 *
	 * @param event 外部 API 成功完成事件
	 */
	@Async
	@EventListener
	public void onSucceeded(OutboundApiSucceededEvent event) {
		String system = event.system();
		OutboundApiSucceededEventData data = event.data();

		RecordSuccessOutboundApiCommand command = new RecordSuccessOutboundApiCommand(
				data.savedId(),
				data.apiPath(),
				data.httpMethod(),
				data.responseBody(),
				data.durationMs()
		);

		applicationService.handleOutboundApiSucceeded(system, command);
	}

	/**
	 * 處理外部 API 呼叫「失敗」事件
	 *
	 * @param event 外部 API 呼叫失敗事件
	 */
	@Async
	@EventListener
	public void handleFailed(OutboundApiFailedEvent event) {
		String system = event.system();
		OutboundApiFailedEventData data = event.data();

		RecordFailedOutboundApiCommand command = new RecordFailedOutboundApiCommand(
				data.savedId(),
				data.apiPath(),
				data.errorMessage(),
				data.responseBody(),
				data.httpMethod(),
				data.durationMs()
		);

		applicationService.handleOutboundApiFailed(system, command);
	}
}
