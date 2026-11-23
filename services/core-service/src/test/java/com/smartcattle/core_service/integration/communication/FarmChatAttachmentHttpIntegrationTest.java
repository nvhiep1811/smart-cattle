package com.smartcattle.core_service.integration.communication;

import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

class FarmChatAttachmentHttpIntegrationTest extends FarmChatAttachmentFixture {
    private User outsider,admin;
    @Test void actualParticipantReadsButOwnerWithoutParticipationAndAdminCannot() throws Exception {
        UUID id=ready();assertThat(send("file",null,List.of(id)).getResponse().getStatus()).isEqualTo(201);
        outsider=users.saveAndFlush(User.builder().username("outsider_"+UUID.randomUUID()).email(UUID.randomUUID()+"@example.test").password("unused").build());
        admin=users.saveAndFlush(User.builder().username("admin_"+UUID.randomUUID()).email(UUID.randomUUID()+"@example.test").password("unused").platformRole(PlatformRole.SUPER_ADMIN).build());
        jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE farm_id=? AND user_id=?",farm,actor.getId());
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FARM_OWNER','ACTIVE')",UUID.randomUUID(),farm,outsider.getId());
        assertThat(download(worker,id,"")).isEqualTo(200);
        assertThat(download(outsider,id,"")).isEqualTo(404);
        assertThat(download(admin,id,"/admin")).isEqualTo(403);
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE id=?",workerMembership);
        assertThat(download(worker,id,"")).isEqualTo(403);
    }
    @Test void boundRetentionDoesNotFollowUploadIntentTtl() throws Exception {
        UUID id=ready();assertThat(send("file",null,List.of(id)).getResponse().getStatus()).isEqualTo(201);
        jdbc.update("UPDATE attachments SET expires_at=clock_timestamp()-interval '1 day' WHERE id=?",id);
        assertThat(download(actor,id,"")).isEqualTo(200);
    }
    private int download(User user,UUID id,String prefix) throws Exception {
        return mvc.perform(get(prefix+"/attachments/{id}/content",id).header("Authorization","Bearer "+tokens.generateToken(user))
                .header("X-Farm-Id",farm).with(r->{r.setRemoteAddr(ip);return r;})).andReturn().getResponse().getStatus();
    }
    @Override @AfterEach protected void cleanup() {
        super.cleanup();
        if(outsider!=null) users.deleteById(outsider.getId());
        if(admin!=null) users.deleteById(admin.getId());
    }
}
