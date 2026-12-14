package ix.ginas.utils;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import gsrs.module.substance.repository.SubstanceRepository;
import gsrs.springUtils.StaticContextAccessor;
import ix.ginas.models.v1.SubstanceReference;
import ix.utils.UUIDUtil;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

public class JsonSubstanceUtils {

    private static final String REFERENCES_FIELD = "references";
    private static final String UUID_FIELD = "uuid";

    private static final String LINKING_ID_FIELD = "linkingID";
    private static final String REF_UUID_FIELD = "refuuid";
    private static final String APPROVAL_ID_FIELD = "approvalID";
    private static final String REF_PNAME_FIELD = "refPname";

    /**
     * A bare substance code that may be used without a code system, i.e. exactly 10 uppercase
     * alphanumeric characters such as {@code "NQ7W02PF6S"}.
     */
    private static final Pattern BARE_CODE_PATTERN = Pattern.compile("[A-Z0-9]{10}");

    /**
     * Replaces every reference UUID (a textual entry inside a "references" array) with the
     * index of the corresponding object in the root "references" list.
     *
     * <p>The mapping is built from the "references" list found in the root of the tree:
     * {@code uuid -> position in that list}. Every "references" list found anywhere in the
     * tree is then scanned and each textual entry matching a known UUID is replaced by a
     * textual entry holding the corresponding index. Entries that are not textual, or that
     * do not match a known UUID, are left untouched.</p>
     *
     * <p>The tree is modified in place.</p>
     *
     * @param tree the substance tree to transform, may be {@code null}
     */
    public static void uuid2index(JsonNode tree){
        if (tree != null && tree.isObject()) {
            replaceTextualReferences(tree, false);
        }
    }

    /**
     * Reverts the transformation done by {@link #uuid2index(JsonNode)}: every textual
     * entry inside a "references" array that holds an index of the root "references" list is
     * replaced with the UUID of that reference, keeping the entry a textual node.
     *
     * <p>The mapping is built from the "references" list found in the root of the tree:
     * {@code position in that list -> uuid}. Entries that are not textual, or whose text does
     * not match an existing index, are left untouched.</p>
     *
     * <p>The tree is modified in place.</p>
     *
     * @param tree the substance tree to transform, may be {@code null}
     */
    public static void index2uuid(JsonNode tree){
        if (tree != null && tree.isObject()) {
            replaceTextualReferences(tree, true);
        }
    }

    /**
     * Replaces every textual entry of every "references" array in the tree whose text is a key
     * of the given mapping with the mapped value, keeping the entry a textual node.
     */
    private static void replaceTextualReferences(JsonNode tree, boolean reverse) {
        HashMap<String, String> map = new HashMap<>();
        JsonNode references = tree.get(REFERENCES_FIELD);
        if (references == null || !references.isArray()) {
            return;
        }
        for (int i = 0; i < references.size(); i++) {
            JsonNode referenceNode = references.get(i);
            if (referenceNode == null || !referenceNode.isObject()) {
                continue;
            }
            ObjectNode reference = (ObjectNode) referenceNode;
            JsonNode uuid = reference.get(UUID_FIELD);
            if (uuid == null || !uuid.isTextual()) {
                String uuidStr = UUID.randomUUID().toString();
                reference.put(UUID_FIELD, uuidStr);
                uuid = reference.get(UUID_FIELD);
            }
            if (reverse) {
                map.put(String.valueOf(i), uuid.asText());
            } else {
                map.put(uuid.asText(), String.valueOf(i));
            }
        }
        if (map.isEmpty()) {
            return;
        }
        for (JsonNode referencesNode : tree.findValues(REFERENCES_FIELD)) {
            if (!referencesNode.isArray()) {
                continue;
            }
            ArrayNode refs = (ArrayNode) referencesNode;
            for (int i = 0; i < refs.size(); i++) {
                JsonNode ref = refs.get(i);
                if (!ref.isTextual()) {
                    continue;
                }
                String replacement = map.get(ref.asText());
                if (replacement != null) {
                    refs.set(i, TextNode.valueOf(replacement));
                }
            }
        }
    }

    /**
     * Re-links the stale substance references of the given tree to the substance currently stored
     * in the database.
     *
     * <p>Every object node holding a textual "linkingID" is treated as a substance reference. The
     * "linkingID" is a comma separated list of {@code codeSystem:code} entries (the primary
     * identifiers of the substance the reference points to). Each entry is used to look the
     * substance up in the {@link SubstanceRepository}; the first entry that resolves to a substance
     * is used to overwrite the reference's "refuuid", "approvalID" and "refPname" with the
     * current values of that substance. References that cannot be resolved are left untouched.</p>
     *
     * <p>Only stale references are re-linked: when the reference's own "refuuid" still resolves to
     * a substance in the repository the reference is already valid and is left as is.</p>
     *
     * <p>Since JSON nodes do not know their parent, the tree is walked recursively and the node
     * owning the "linkingID" entry is the object modified.</p>
     *
     * <p>The tree is modified in place.</p>
     *
     * @param tree the substance tree to re-link, may be {@code null}
     */
    public static void relinkSubstanceReference(JsonNode tree){
        if (tree == null) {
            return;
        }
        SubstanceRepository substanceRepository =
                StaticContextAccessor.getOptionalBean(SubstanceRepository.class).orElse(null);
        if (substanceRepository == null) {
            return;
        }
        relinkReference(tree, substanceRepository);
    }

    /**
     * Re-links the given node if it is a substance reference and then walks its whole subtree.
     *
     * <p>A substance reference is an object node holding a textual "linkingID", i.e. a comma
     * separated list of {@code codeSystem:code} entries of the primary identifiers of the substance
     * the reference points to. Each entry is used to look that substance up in the
     * {@link SubstanceRepository} and the first entry resolving to a substance overwrites the
     * "refuuid", "approvalID" and "refPname" fields of the owning node. References that cannot
     * be resolved are left untouched.</p>
     *
     * <p>A reference is only re-linked when its stored "refuuid" does not point to any substance
     * currently in the repository: when {@code findSummaryByUuid} returns a match the reference is
     * already valid and is left as is. A missing or non-UUID "refuuid" cannot point to a
     * substance, so such a reference is re-linked when its "linkingID" resolves.</p>
     *
     * <p>Since JSON nodes do not know their parent, the node owning the "linkingID" entry is the
     * node modified; children are always re-linked against their own "linkingID", if any.</p>
     *
     * @param node the node to re-link and to walk, may be {@code null}
     * @param substanceRepository the repository used to resolve the referenced substances
     */
    private static void relinkReference(JsonNode node, SubstanceRepository substanceRepository) {
        if (node == null) {
            return;
        }
        if (node.isObject()) {
            ObjectNode reference = (ObjectNode) node;
            JsonNode linkingID = reference.get(LINKING_ID_FIELD);
            if (linkingID != null && linkingID.isTextual() && isUnresolved(reference, substanceRepository)) {
                for (String[] code : parseLinkingID(linkingID.asText())) {
                    List<SubstanceRepository.SubstanceSummary> matches = substanceRepository
                            .findByCodes_CodeAndCodes_CodeSystem(code[1], code[0]);
                    if (matches == null || matches.isEmpty()) {
                        continue;
                    }
                    SubstanceReference relinked = matches.get(0).toSubstanceReference();
                    if (relinked == null) {
                        continue;
                    }
                    setTextOrNull(reference, REF_UUID_FIELD, relinked.refuuid);
                    setTextOrNull(reference, APPROVAL_ID_FIELD, relinked.approvalID);
                    setTextOrNull(reference, REF_PNAME_FIELD, relinked.refPname);
                    break;
                }
            }
            for (JsonNode child : reference) {
                relinkReference(child, substanceRepository);
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                relinkReference(child, substanceRepository);
            }
        }
    }

    /**
     * Parses a "linkingID" value into its {@code {codeSystem, code}} pairs.
     *
     * <p>The expected format is a comma separated list of {@code codeSystem:code} entries, e.g.
     * {@code "FDA UNII:2Z5JOV1PPN,CAS:1234-56-7"}. Blank entries, and entries that do not hold
     * both a code system and a code, are skipped.</p>
     *
     * <p>A bare entry of exactly 10 uppercase alphanumeric characters and no colon is treated as
     * an FDA UNII code, so {@code "NQ7W02PF6S"} is equivalent to
     * {@code "FDA UNII:NQ7W02PF6S"}. Any other entry without a colon is skipped.</p>
     *
     * @param linkingID the text of the "linkingID" entry, may be {@code null}
     * @return the parsed pairs, never {@code null}
     */
    private static List<String[]> parseLinkingID(String linkingID) {
        List<String[]> codes = new ArrayList<>();
        if (linkingID == null) {
            return codes;
        }
        for (String entry : linkingID.split(",")) {
            String[] codePair = entry.split(":", 2);
            if (codePair.length < 2) {
                String bareCode = entry.trim();
                if (!BARE_CODE_PATTERN.matcher(bareCode).matches()) {
                    continue;
                }
                codePair = new String[]{"FDA UNII", bareCode};
            }
            codePair[0] = codePair[0].trim();
            codePair[1] = codePair[1].trim();
            if (codePair[0].isEmpty() || codePair[1].isEmpty()) {
                continue;
            }
            codes.add(codePair);
        }
        return codes;
    }

    /**
     * Tells whether the "refuuid" of the given reference fails to resolve to a substance in the
     * repository, which means the reference has to be re-linked.
     *
     * <p>A missing or non-UUID "refuuid" cannot point at any substance, so it is reported as
     * unresolved and the reference is re-linked when its "linkingID" resolves.</p>
     */
    private static boolean isUnresolved(ObjectNode reference, SubstanceRepository substanceRepository) {
        JsonNode refuuid = reference.get(REF_UUID_FIELD);
        if (refuuid == null || !refuuid.isTextual()) {
            return true;
        }
        String text = refuuid.asText();
        if (!UUIDUtil.isUUID(text)) {
            return true;
        }
        return !substanceRepository.findSummaryByUuid(UUID.fromString(text)).isPresent();
    }

    /**
     * Sets the given field to the given text, or to a JSON null when the value is {@code null} so
     * that a stale value of the reference is never kept.
     */
    private static void setTextOrNull(ObjectNode node, String field, String value) {
        if (value == null) {
            node.putNull(field);
        } else {
            node.put(field, value);
        }
    }
}
