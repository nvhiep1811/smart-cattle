package com.smartcattle.core_service.domain.notifications.repository;

import com.smartcattle.core_service.domain.notifications.dto.NotificationPreferences;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import com.smartcattle.core_service.domain.notifications.dto.NotificationPreferences.Channel;
import com.smartcattle.core_service.domain.notifications.dto.NotificationPreferences.Type;

@Repository
@RequiredArgsConstructor
public class NotificationPreferenceRepository {
    private final JdbcTemplate jdbc;

    public void lock(UUID membership) {
        jdbc.queryForList("SELECT id FROM notification_preferences WHERE farm_membership_id=? FOR UPDATE", UUID.class, membership);
    }

    public Optional<NotificationPreferences> find(UUID membership) {
        return jdbc.query("SELECT * FROM notification_preferences WHERE farm_membership_id=?", (r, n) ->
                new NotificationPreferences(
                        Arrays.stream((String[]) r.getArray("enabled_types").getArray()).map(Type::valueOf)
                                .collect(Collectors.toCollection(TreeSet::new)),
                        Arrays.stream((String[]) r.getArray("channels").getArray()).map(Channel::valueOf)
                                .collect(Collectors.toCollection(TreeSet::new)),
                        r.getBoolean("quiet_hours_enabled"), r.getObject("quiet_hours_start", LocalTime.class),
                        r.getObject("quiet_hours_end", LocalTime.class), r.getString("time_zone")), membership)
                .stream().findFirst();
    }

    public void replace(UUID membership, NotificationPreferences preferences) {
        jdbc.update("""
                INSERT INTO notification_preferences
                    (id, farm_membership_id, enabled_types, channels, quiet_hours_enabled,
                     quiet_hours_start, quiet_hours_end, time_zone)
                VALUES (?, ?, string_to_array(?, ','), string_to_array(?, ','), ?, ?, ?, ?)
                ON CONFLICT (farm_membership_id) DO UPDATE SET
                    enabled_types=EXCLUDED.enabled_types, channels=EXCLUDED.channels,
                    quiet_hours_enabled=EXCLUDED.quiet_hours_enabled,
                    quiet_hours_start=EXCLUDED.quiet_hours_start, quiet_hours_end=EXCLUDED.quiet_hours_end,
                    time_zone=EXCLUDED.time_zone, updated_at=CURRENT_TIMESTAMP
                """, UUID.randomUUID(), membership, names(preferences.enabledTypes()), names(preferences.channels()),
                preferences.quietHoursEnabled(), preferences.quietHoursStart(), preferences.quietHoursEnd(), preferences.timeZone());
    }

    private String names(Set<? extends Enum<?>> values) {
        return values.stream().map(e -> e.name()).sorted().collect(Collectors.joining(","));
    }
}
