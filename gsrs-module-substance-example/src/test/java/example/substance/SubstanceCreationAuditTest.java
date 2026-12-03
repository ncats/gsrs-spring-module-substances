package example.substance;

import gsrs.substances.tests.AbstractSubstanceJpaEntityTest;
import gsrs.junit.TimeTraveller;
import ix.ginas.modelBuilders.SubstanceBuilder;
import ix.ginas.models.v1.Substance;
import ix.core.models.Principal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.data.domain.AuditorAware;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.node.ObjectNode;

import java.util.Date;
import java.util.Optional;
import java.time.temporal.ChronoUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.when;

@WithMockUser(username = "admin", roles = "Admin")
class SubstanceCreationAuditTest extends AbstractSubstanceJpaEntityTest {
    @RegisterExtension
    TimeTraveller timeTraveller = new TimeTraveller();

    @MockitoBean
    private AuditorAware<Principal> auditor;

    @Test
    void proteinCreationAuditSurvivesSequenceEdit() throws Exception {
        assertProteinCreationAuditSurvivesEdit(true, false);
    }

    @Test
    void proteinCreationAuditSurvivesNameEdit() throws Exception {
        assertProteinCreationAuditSurvivesEdit(false, false);
    }

    @Test
    void proteinCreationAuditSurvivesSequenceEditWithoutValidation() throws Exception {
        assertProteinCreationAuditSurvivesEdit(true, true);
    }

    @Test
    void proteinCreationAuditSurvivesNameEditWithoutValidation() throws Exception {
        assertProteinCreationAuditSurvivesEdit(false, true);
    }

    private void assertProteinCreationAuditSurvivesEdit(boolean editSequence, boolean ignoreValidation) throws Exception {
        // The real auditor uses a separate transaction, which cannot see the test's uncommitted user.
        Principal admin = principalRepository.findDistinctByUsernameIgnoreCase("admin");
        when(auditor.getCurrentAuditor()).thenReturn(Optional.of(admin));
        Substance created = assertCreated(new SubstanceBuilder().asProtein()
                .addName("Protein creation audit")
                .addSubunitWithDefaultReference("ACDEFGHIK").buildJson());
        entityManager.flush();
        entityManager.clear();
        Substance stored = substanceRepository.findById(created.getUuid()).orElseThrow();
        assertNotNull(stored.created, "Creation date immediately after registration");
        assertNotNull(stored.createdBy, "Creator immediately after registration");
        Date creationDate = stored.created;
        String creator = stored.createdBy.username;
        Principal editor = createUser("audit-editor");
        entityManager.flush();
        when(auditor.getCurrentAuditor()).thenReturn(Optional.of(editor));
        timeTraveller.jumpAhead(1, ChronoUnit.DAYS);

        ObjectNode updateJson = (ObjectNode) stored.toFullJsonNode();
        updateJson.put("changeReason", "Correct protein");
        if (editSequence) {
            ((ObjectNode) updateJson.at("/protein/subunits/0")).put("sequence", "ACDEFGHIKLM");
        } else {
            ((ObjectNode) updateJson.at("/names/0")).put("name", "Protein creation audit corrected");
        }
        if (ignoreValidation) {
            updateJson.remove("created");
            updateJson.remove("createdBy");
            assertEquals(gsrs.service.GsrsEntityService.UpdateResult.STATUS.UPDATED,
                    substanceEntityService.updateEntityWithoutValidation(updateJson).getStatus());
        } else {
            assertUpdated(updateJson);
        }
        entityManager.flush();
        entityManager.clear();
        Substance reopened = substanceRepository.findById(created.getUuid()).orElseThrow();
        assertAll(
                () -> assertEquals(creationDate, reopened.created, "Edit must retain creation date"),
                () -> assertEquals(creator, reopened.createdBy == null ? null : reopened.createdBy.username,
                        "Edit must retain creator"),
                () -> assertEquals("AUDIT-EDITOR", reopened.lastEditedBy.username, "Last editor must change"),
                () -> assertEquals(timeTraveller.getCurrentDate(), reopened.lastEdited, "Last edit date must change"),
                () -> assertEquals("2", reopened.version, "Edit must increment the version"));
    }
}
