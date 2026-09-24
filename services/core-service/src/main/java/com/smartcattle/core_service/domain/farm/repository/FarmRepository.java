package com.smartcattle.core_service.domain.farm.repository;

import com.smartcattle.core_service.domain.farm.entity.Farm;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.UUID;

public interface FarmRepository extends JpaRepository<Farm, UUID> { }
