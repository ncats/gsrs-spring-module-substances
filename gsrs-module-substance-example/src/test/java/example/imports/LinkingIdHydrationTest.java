package example.imports;

import example.GsrsModuleSubstanceApplication;
import gsrs.module.substance.SubstanceEntityService;
import gsrs.service.GsrsEntityService;
import gsrs.substances.tests.AbstractSubstanceJpaFullStackEntityTest;
import ix.core.EntityFetcher;
import ix.core.util.EntityUtils;
import ix.ginas.modelBuilders.ChemicalSubstanceBuilder;
import ix.ginas.models.v1.ChemicalSubstance;
import ix.ginas.models.v1.Substance;
import ix.ginas.models.v1.SubstanceReference;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;

import java.util.Optional;
import java.util.UUID;

/**
 * Verifies that the transient linkingID cache of a SubstanceReference is filled when the reference is
 * loaded from the database, so that serialization never needs to run a query.
 */
@SpringBootTest(classes = GsrsModuleSubstanceApplication.class)
public class LinkingIdHydrationTest extends AbstractSubstanceJpaFullStackEntityTest {

    @Autowired
    protected SubstanceEntityService substanceEntityService;

    @WithMockUser(username = "admin", roles = "Admin")
    @Test
    public void testLinkingIdIsHydratedFromDatabase() throws Exception {
        ChemicalSubstanceBuilder targetBuilder = new ChemicalSubstanceBuilder();
        targetBuilder.addName("hydration target");
        targetBuilder.setStructureWithDefaultReference("c1ccccc1");
        targetBuilder.addCode("FDA UNII", "HYDRATION01");
        UUID targetUuid = UUID.randomUUID();
        targetBuilder.setUUID(targetUuid);
        ChemicalSubstance target = targetBuilder.build();

        GsrsEntityService.CreationResult<Substance> targetResult =
                substanceEntityService.createEntity(target.toFullJsonNode());
        Assertions.assertTrue(targetResult.isCreated());

        ChemicalSubstanceBuilder ownerBuilder = new ChemicalSubstanceBuilder();
        ownerBuilder.addName("hydration owner");
        ownerBuilder.setStructureWithDefaultReference("c1ccccc1O");
        ownerBuilder.addRelationshipTo(target, "PARENT->SALT/SOLVATE");
        UUID ownerUuid = UUID.randomUUID();
        ownerBuilder.setUUID(ownerUuid);
        ChemicalSubstance owner = ownerBuilder.build();

        GsrsEntityService.CreationResult<Substance> ownerResult =
                substanceEntityService.createEntity(owner.toFullJsonNode());
        Assertions.assertTrue(ownerResult.isCreated());

        Substance loaded = (Substance) EntityFetcher
                .of(EntityUtils.Key.of(Substance.class, ownerUuid))
                .getIfPossible()
                .orElse(null);
        Assertions.assertNotNull(loaded);

        Optional<SubstanceReference> reference = loaded.relationships.stream()
                .map(r -> r.relatedSubstance)
                .filter(r -> r != null && targetUuid.toString().equals(r.refuuid))
                .findFirst();

        Assertions.assertTrue(reference.isPresent(), "the relationship to the target substance must be loaded");
        Assertions.assertEquals("FDA UNII:HYDRATION01", reference.get().linkingID);

        //serializing must not run a query and must keep the hydrated value
        String serialized = loaded.toFullJsonNode().toString();
        Assertions.assertTrue(serialized.contains("FDA UNII:HYDRATION01"),
                "the linkingID must be part of the serialized substance");
    }
}
