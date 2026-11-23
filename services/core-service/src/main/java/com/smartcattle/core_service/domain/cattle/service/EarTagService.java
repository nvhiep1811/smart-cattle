package com.smartcattle.core_service.domain.cattle.service;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.cattle.dto.EarTagDtos.AddRequest;
import com.smartcattle.core_service.domain.cattle.dto.EarTagDtos.Added;
import com.smartcattle.core_service.domain.cattle.dto.EarTagDtos.Stock;
import com.smartcattle.core_service.domain.cattle.dto.EarTagDtos.Tag;
import com.smartcattle.core_service.domain.cattle.repository.EarTagRepository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The ear-tag stock (kho thẻ tai): the owner adds tags bought in and writes off lost ones; everyone of the farm reads it
 * (intake picks a free tag). A tag's state follows the herd by code, so nothing else has to keep it up to date.
 */
@Service
@RequiredArgsConstructor
public class EarTagService implements com.smartcattle.core_service.domain.cattle.api.EarTagStock {
    private static final List<String> STATES = List.of("FREE", "ISSUING", "ON_CATTLE", "NEEDS_REPLACEMENT", "LEFT", "LOST");
    private final FarmCommandGuard guard;
    private final EarTagRepository repo;

    @Transactional(readOnly = true)
    public Stock list(UUID farm, String status) {
        guard.authorize(farm, false);
        if (status != null && !STATES.contains(status)) throw new AppException(ErrorCode.INVALID_INPUT, "Unknown tag status");
        var all = repo.list(farm);
        var counts = new LinkedHashMap<String, Integer>();
        for (String s : STATES) counts.put(s, (int) all.stream().filter(t -> t.status().equals(s)).count());
        return new Stock(status == null ? all : all.stream().filter(t -> t.status().equals(status)).toList(), counts);
    }

    @Transactional
    public Added add(UUID farm, AddRequest r) {
        UUID actor = guard.lock(farm, true);
        var codes = r.codes().stream().map(c -> c.strip().toUpperCase(java.util.Locale.ROOT)).distinct().toList();
        return new Added(repo.add(farm, codes, actor));
    }

    @Override
    public List<String> notFree(UUID farm, List<String> codes) {
        var free = repo.list(farm).stream().filter(t -> t.status().equals("FREE")).map(Tag::code).collect(java.util.stream.Collectors.toSet());
        return codes.stream().filter(c -> !free.contains(c)).toList();
    }

    @Override
    public List<String> known(UUID farm, List<String> codes) {
        return repo.known(farm, codes);
    }

    /** Only a free tag is written off: one a cow wears or wore stays with that cow's record. */
    @Transactional
    public Tag lose(UUID farm, UUID id, String note) {
        guard.lock(farm, true);
        Tag tag = find(farm, id);
        if (!tag.status().equals("FREE")) throw new AppException(ErrorCode.CONFLICT, "Only a free tag is written off");
        repo.lose(farm, id, note == null || note.isBlank() ? null : note.strip());
        return find(farm, id);
    }

    /** The tag of a cow still in the herd fell off or broke: it waits to be put back with the same number. */
    @Transactional
    public Tag fell(UUID farm, UUID id, String note) {
        UUID actor = guard.lock(farm, true);
        Tag tag = find(farm, id);
        if (!tag.status().equals("ON_CATTLE")) throw new AppException(ErrorCode.CONFLICT, "Only a tag a cow in the herd wears falls off");
        repo.fell(farm, id, note == null || note.isBlank() ? null : note.strip(), actor);
        return find(farm, id);
    }

    /** The cow wears the same number again. */
    @Transactional
    public Tag retagged(UUID farm, UUID id) {
        guard.lock(farm, true);
        Tag tag = find(farm, id);
        if (!tag.status().equals("NEEDS_REPLACEMENT")) throw new AppException(ErrorCode.CONFLICT, "The tag is not waiting to be put back");
        repo.retagged(farm, id);
        return find(farm, id);
    }

    private Tag find(UUID farm, UUID id) {
        return repo.list(farm).stream().filter(t -> t.id().equals(id)).findFirst()
                .orElseThrow(() -> new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm"));
    }
}
