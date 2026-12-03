package example.substance;

import example.GsrsModuleSubstanceApplication;
import gsrs.AuditConfig;
import gsrs.repository.UserProfileRepository;
import gsrs.startertests.GsrsFullStackTest;
import gsrs.substances.tests.AbstractSubstanceJpaFullStackEntityTest;
import ix.core.models.Principal;
import ix.ginas.modelBuilders.SubstanceBuilder;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.AuditorAware;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.securityContext;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = GsrsModuleSubstanceApplication.class)
@ActiveProfiles("test")
@WithMockUser(username = "admin", roles = "Admin")
@GsrsFullStackTest(dirtyMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ProteinCreationAuditFullStackTest extends AbstractSubstanceJpaFullStackEntityTest {
    @Autowired
    private WebApplicationContext context;

    @Autowired
    private AuditorAware<Principal> auditor;

    @Autowired
    private UserProfileRepository users;

    @Test
    void manualProteinPostPopulatesCreationAuditBeforeAnyEdit() throws Exception {
        assertInstanceOf(AuditConfig.SecurityAuditor.class, auditor);
        ((AuditConfig.SecurityAuditor) auditor).clearCache();
        assertTrue(auditor.getCurrentAuditor().isPresent(), "The committed admin user must be visible to the real auditor");
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            var admin = users.findByUser_UsernameIgnoreCase("admin");
            admin.active = true;
            admin.setIsDirty("active");
            admin.setPassword("protein-audit-test-password");
            users.saveAndFlush(admin);
        });
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        doAnswer(invocation -> {
            ((Runnable) invocation.getArgument(0)).run();
            return null;
        }).when(mockTaskExecutor).execute(any(Runnable.class));

        for (int variant = 0; variant < 6; variant++) {
            ObjectNode payload = (ObjectNode) new SubstanceBuilder().asProtein()
                    .addName("Manual protein creation audit " + variant)
                    .addSubunitWithDefaultReference("ACDEFGHIK").buildJson();
            if (variant % 3 == 0) {
                payload.remove("uuid");
            } else {
                payload.put("uuid", UUID.randomUUID().toString());
            }
            if (variant % 3 == 2) {
                payload.putNull("created");
                payload.putNull("createdBy");
                payload.putNull("lastEdited");
                payload.putNull("lastEditedBy");
            }
            MockHttpServletRequestBuilder request = post("/api/v1/substances")
                    .queryParam("view", "internal").with(csrf())
                    .contentType(MediaType.APPLICATION_JSON).content(payload.toString());
            if (variant < 3) {
                request.with(user("admin").roles("Admin"));
            } else {
                request.with(securityContext(SecurityContextHolder.createEmptyContext()))
                        .header("auth-username", "admin")
                        .header("auth-password", "protein-audit-test-password");
            }
            String response = mvc.perform(request)
                    .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
            UUID uuid = UUID.fromString(JsonMapper.builderWithJackson2Defaults().build()
                    .readTree(response).get("uuid").asText());
            Object[] audit = new TransactionTemplate(transactionManager).execute(status ->
                    entityManager.createQuery("select s.created, creator.username, s.lastEdited, s.version "
                                    + "from Substance s left join s.createdBy creator where s.uuid = :uuid", Object[].class)
                            .setParameter("uuid", uuid).getSingleResult());
            assertNotNull(audit);
            assertAll("Audit immediately after POST variant " + variant,
                    () -> assertNotNull(audit[0], "created"),
                    () -> assertEquals("admin", String.valueOf(audit[1]).toLowerCase(), "createdBy"),
                    () -> assertNotNull(audit[2], "lastEdited"),
                    () -> assertEquals("1", audit[3], "version"));
        }
    }
}
