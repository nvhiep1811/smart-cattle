package com.smartcattle.core_service.domain.auth.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.repository.WebAuthnCredentialRepository;
import com.smartcattle.core_service.domain.farm.entity.Farm;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.farm.repository.FarmMembershipRepository;
import com.smartcattle.core_service.domain.farm.service.FarmAccountMemberships;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Auth JSON must preserve membership order/status, not reinterpret the projection as access evidence. */
class AuthMembershipWireTest {
    private static final UUID USER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private final FarmMembershipRepository memberships = mock(FarmMembershipRepository.class);
    private final WebAuthnCredentialRepository credentials = mock(WebAuthnCredentialRepository.class);
    // A mocked repository answers "no language picked" (an empty Optional) for the profile's locale.
    private final AuthService auth = new AuthService(mock(UserRepository.class), credentials, null, null, null, null,
            new FarmAccountMemberships(memberships), null, null, null, null, null, null, null);

    @Test void bothMappersKeepMembershipOrderAndInactiveStatesWithoutAddingEntityFields() throws Exception {
        User user = User.builder().id(USER).username("owner").email("owner@example.invalid").build();
        when(credentials.existsByUser(user)).thenReturn(true);
        when(memberships.findByUserId(USER)).thenReturn(List.of(
                membership("2", "4", "Farm A", FarmRole.FARM_OWNER, FarmMembership.Status.ACTIVE, Farm.Status.ACTIVE),
                membership("3", "5", "Farm B", FarmRole.FIELD_WORKER, FarmMembership.Status.DISABLED, Farm.Status.SUSPENDED)));
        var projection = auth.toUserDto(user);
        String expected = """
                [{"id":"00000000-0000-0000-0000-000000000004","farmId":"00000000-0000-0000-0000-000000000002",
                  "farmName":"Farm A","role":"FARM_OWNER","status":"ACTIVE","farmStatus":"ACTIVE"},
                 {"id":"00000000-0000-0000-0000-000000000005","farmId":"00000000-0000-0000-0000-000000000003",
                  "farmName":"Farm B","role":"FIELD_WORKER","status":"DISABLED","farmStatus":"SUSPENDED"}]
                """;
        var jackson2 = new ObjectMapper();
        var tree2 = jackson2.readTree(jackson2.writeValueAsString(projection));
        assertThat(tree2.get("memberships")).isEqualTo(jackson2.readTree(expected));
        assertThat(tree2.get("hasPasskey").booleanValue()).isTrue();
        var jackson3 = JsonMapper.builder().build();
        var tree3 = jackson3.readTree(jackson3.writeValueAsString(projection));
        assertThat(tree3.get("memberships")).isEqualTo(jackson3.readTree(expected));
        assertThat(tree3.get("hasPasskey").booleanValue()).isTrue();
    }

    @Test void anAccountWithoutMembershipsStillReceivesAnEmptyArray() {
        User user = User.builder().id(USER).build();
        when(memberships.findByUserId(USER)).thenReturn(List.of());
        assertThat(auth.toUserDto(user).getMemberships()).isEmpty();
    }

    private FarmMembership membership(String farmSuffix, String membershipSuffix, String name, FarmRole role,
            FarmMembership.Status status, Farm.Status farmStatus) {
        Farm farm = new Farm();
        farm.setId(UUID.fromString("00000000-0000-0000-0000-00000000000" + farmSuffix));
        farm.setName(name);
        farm.setStatus(farmStatus);
        FarmMembership membership = new FarmMembership();
        membership.setId(UUID.fromString("00000000-0000-0000-0000-00000000000" + membershipSuffix));
        membership.setFarm(farm);
        membership.setFarmRole(role);
        membership.setStatus(status);
        return membership;
    }
}
