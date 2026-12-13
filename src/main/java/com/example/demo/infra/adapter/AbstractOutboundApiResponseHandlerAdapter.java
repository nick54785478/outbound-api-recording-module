package com.example.demo.infra.adapter;

import com.example.demo.application.port.out.OutboundApiResponseHandlerPort;
import com.example.demo.application.shared.command.RecordFailedOutboundApiCommand;
import com.example.demo.application.shared.command.RecordSuccessOutboundApiCommand;
import com.example.demo.infra.persistence.entity.OutboundApiRecord;
import com.example.demo.infra.persistence.repository.OutboundApiRecordRepository;

/**
 * Outbound API 回應處理抽象基底適配器（Template Method Pattern）
 *
 * <p>
 * 封裝所有外部微服務共通的資料庫結案流程（依 {@code savedId} 查詢並更新 {@link OutboundApiRecord} 狀態），
 * 同時保留 {@link #afterSuccess(OutboundApiRecord, RecordSuccessOutboundApiCommand)} 與
 * {@link #afterFailure(OutboundApiRecord, RecordFailedOutboundApiCommand)} 擴充點（Hook Methods），
 * 讓各個別外部微服務專屬的 Response Handler Adapter 可在維持獨立客製邊界的前提下，避免重複撰寫標準寫表樣板碼。
 * </p>
 */
abstract class AbstractOutboundApiResponseHandlerAdapter implements OutboundApiResponseHandlerPort {

	private final OutboundApiRecordRepository outboundApiRecordRepository;

	/**
	 * 建構子：注入 API 呼叫紀錄 Repository
	 *
	 * @param outboundApiRecordRepository {@link OutboundApiRecordRepository}
	 */
	protected AbstractOutboundApiResponseHandlerAdapter(OutboundApiRecordRepository outboundApiRecordRepository) {
		this.outboundApiRecordRepository = outboundApiRecordRepository;
	}

	/**
	 * 處理外部 API 呼叫成功後的標準結案流程
	 *
	 * @param command 成功回應結果封裝 Command
	 */
	@Override
	public final void handleSuccess(RecordSuccessOutboundApiCommand command) {
		outboundApiRecordRepository.findById(command.savedId()).ifPresent(outboundApiRecord -> {
			outboundApiRecord.markSuccess(command);
			OutboundApiRecord saved = outboundApiRecordRepository.save(outboundApiRecord);
			afterSuccess(saved, command);
		});
	}

	/**
	 * 處理外部 API 呼叫失敗後的標準結案流程
	 *
	 * @param command 失敗結果封裝 Command
	 */
	@Override
	public final void handleFailure(RecordFailedOutboundApiCommand command) {
		outboundApiRecordRepository.findById(command.savedId()).ifPresent(outboundApiRecord -> {
			outboundApiRecord.markFailed(command);
			OutboundApiRecord saved = outboundApiRecordRepository.save(outboundApiRecord);
			afterFailure(saved, command);
		});
	}

	/**
	 * 成功結案後的客製擴充點（Hook Method），子類可依個別外部微服務需求覆寫（例如發送通知、指標統計）
	 *
	 * @param record  已更新並儲存的 API 呼叫紀錄實體
	 * @param command 成功回應結果封裝 Command
	 */
	protected void afterSuccess(OutboundApiRecord record, RecordSuccessOutboundApiCommand command) {
		// 預設無額外動作，供個別外部微服務按需覆寫
	}

	/**
	 * 失敗結案後的客製擴充點（Hook Method），子類可依個別外部微服務需求覆寫（例如觸發告警或補償機制）
	 *
	 * @param record  已更新並儲存的 API 呼叫紀錄實體
	 * @param command 失敗結果封裝 Command
	 */
	protected void afterFailure(OutboundApiRecord record, RecordFailedOutboundApiCommand command) {
		// 預設無額外動作，供個別外部微服務按需覆寫
	}
}
