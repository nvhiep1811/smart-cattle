package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import java.lang.reflect.InvocationTargetException;
import java.sql.ResultSet;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WorkTimeMemberRepositoryTest {
    private static final UUID FARM = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID MEMBER = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final String MEMBERS = " from farm_memberships m join users u on u.id=m.user_id and u.enabled=true where m.farm_id=? and m.status='ACTIVE'";

    @Test void membershipQueryRetainsTenantActiveEnabledNameOrderAndLongPagination() throws Exception {
        var jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenAnswer(call -> {
            assertThat(call.getArguments()).containsExactly("select count(*)" + MEMBERS + " and m.id=?", Long.class, FARM, MEMBER);
            return 12L;
        });
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenAnswer(call -> {
            assertThat(call.getArgument(0, String.class)).isEqualTo("select m.id,coalesce(m.farm_display_name,u.display_name,u.username) full_name" + MEMBERS + " and m.id=? order by m.id limit ? offset ?");
            assertThat(List.of(call.getArguments()).subList(2, 6)).containsExactly(FARM, MEMBER, 100, 214748364700L);
            var row = mock(ResultSet.class);
            when(row.getObject("id", UUID.class)).thenReturn(MEMBER);
            when(row.getString("full_name")).thenReturn("Farm display name");
            return List.of(call.getArgument(1, RowMapper.class).mapRow(row, 0));
        });
        var result = members(new WorkTimeRepository(jdbc), MEMBER, Integer.MAX_VALUE, 100);
        assertThat(result.page().totalElements()).isEqualTo(12);
        assertThat(result.page().page()).isEqualTo(Integer.MAX_VALUE);
        assertThat(result.page().size()).isEqualTo(100);
        var row = result.items().getFirst();
        assertThat(row.getClass().getDeclaredMethod("id").invoke(row)).isEqualTo(MEMBER);
        assertThat(row.getClass().getDeclaredMethod("name").invoke(row)).isEqualTo("Farm display name");
    }

    @Test void emptyTeamPageRemainsEmptyRatherThanNotFound() throws Exception {
        var jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenAnswer(call -> {
            assertThat(call.getArguments()).containsExactly("select count(*)" + MEMBERS, Long.class, FARM);
            return 0L;
        });
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(List.of());
        var result = members(new WorkTimeRepository(jdbc), null, 0, 20);
        assertThat(result.items()).isEmpty();
        assertThat(result.page().totalElements()).isZero();
    }

    @Test void missingFilteredMemberRetainsNotFoundEvenOnAnEmptyPage() throws Exception {
        var jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenReturn(0L);
        assertThatThrownBy(() -> members(new WorkTimeRepository(jdbc), MEMBER, 3, 20))
                .isInstanceOf(OperationsNotFoundException.class);
    }

    private PageResponse<?> members(WorkTimeRepository repository, UUID member, int page, int size) throws Exception {
        try {
            return (PageResponse<?>) repository.getClass()
                    .getMethod("availabilityMembers", UUID.class, UUID.class, int.class, int.class)
                    .invoke(repository, FARM, member, page, size);
        } catch (InvocationTargetException error) {
            if (error.getCause() instanceof RuntimeException cause) throw cause;
            throw error;
        }
    }
}
