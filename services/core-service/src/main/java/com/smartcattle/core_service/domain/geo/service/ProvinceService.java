package com.smartcattle.core_service.domain.geo.service;

import com.smartcattle.core_service.domain.geo.dto.ProvinceDto;
import com.smartcattle.core_service.domain.geo.repository.ProvinceRepository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ProvinceService {
    private final ProvinceRepository repository;

    @Transactional(readOnly = true)
    public List<ProvinceDto> list() {
        return repository.list();
    }

    @Transactional(readOnly = true)
    public String requireKnown(String code) {
        if (code == null) return null;
        if (!code.matches("[0-9]{2}") || !repository.exists(code)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Unknown province code");
        }
        return code;
    }
}
