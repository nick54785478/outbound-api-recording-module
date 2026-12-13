package com.example.demo.infra.adapter;

import org.springframework.stereotype.Component;

import com.example.demo.infra.persistence.repository.OutboundApiRecordRepository;

/**
 * AuthService 專屬回應處理 Outbound Adapter
 *
 * <p>
 * 繼承 {@link AbstractOutboundApiResponseHandlerAdapter} 複用標準結案流程，
 * 若後續 AuthService 需於成功或失敗後執行專屬副作用（如告警、補償），可直接覆寫 {@code afterSuccess} / {@code afterFailure}。
 * </p>
 */
@Component
class AuthServiceApiResponseHandlerAdapter extends AbstractOutboundApiResponseHandlerAdapter {

	AuthServiceApiResponseHandlerAdapter(OutboundApiRecordRepository outboundApiRecordRepository) {
		super(outboundApiRecordRepository);
	}

	@Override
	public String supportSystem() {
		return "AuthService";
	}
}
