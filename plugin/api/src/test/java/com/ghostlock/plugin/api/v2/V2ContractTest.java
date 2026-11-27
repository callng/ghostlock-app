package com.ghostlock.plugin.api.v2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.Test;

public final class V2ContractTest {
    @Test
    public void apiVersionFailuresAndTechnicalDetailAreExact() {
        assertEquals(2, PluginApi.MAJOR);
        assertEquals(0, PluginApi.MINOR);
        assertEquals(List.of(
                "INVALID_INPUT", "NOT_READY", "NOT_AUTHORIZED", "UNSUPPORTED_API",
                "UNSUPPORTED_TARGET", "NOT_FOUND", "AMBIGUOUS_BINDING", "VERSION_CONFLICT",
                "DEPENDENCY_CYCLE", "STALE_REVISION", "IDENTITY_MISMATCH", "RESOURCE_EXHAUSTED",
                "IO_FAILURE", "CANCELLED", "TIMED_OUT", "OPERATION_REFUSED", "UNKNOWN_EFFECT",
                "CONTRACT_FAILURE", "CLEANUP_FAILURE"),
                java.util.Arrays.stream(PluginFailureCode.values()).map(Enum::name).toList());
        PluginException exception = new PluginException(PluginFailureCode.NOT_READY, "尚未准备");
        assertEquals(PluginFailureCode.NOT_READY, exception.code());
        assertEquals("尚未准备", exception.technicalDetail());
        assertEquals("尚未准备", exception.getMessage());
        assertThrows(IllegalArgumentException.class,
                () -> new PluginException(PluginFailureCode.NOT_READY, "line\nbreak"));
        assertThrows(IllegalArgumentException.class,
                () -> new PluginException(PluginFailureCode.NOT_READY, "x".repeat(4097)));
    }

    @Test
    public void identityAndCollectionDtosAreDefensiveAndConsistent() {
        TargetVariant target = new TargetVariant(
                PluginPlatform.ANDROID, PluginArchitecture.ARM64, "arm64-v8a", "release", 28, false);
        assertThrows(IllegalArgumentException.class,
                () -> new TargetVariant(PluginPlatform.UNIVERSAL, PluginArchitecture.ARM64,
                        "universal", "release", 0, true));
        Map<String, PluginDocumentHandle> documents = new LinkedHashMap<>();
        documents.put("first", document("first"));
        documents.put("second", document("second"));
        PublishedOutputSet outputs = new PublishedOutputSet(documents, Map.of());
        documents.clear();
        assertEquals(List.of("first", "second"), outputs.documents().keySet().stream().toList());
        assertThrows(UnsupportedOperationException.class,
                () -> outputs.documents().put("third", document("third")));

        ExactComponentRef backend = new ExactComponentRef(
                new ExactPackageRef(new PackageReleaseRef(new StablePackageRef("publisher", "package"), 1),
                        target, new Sha256("00".repeat(32))),
                "backend", PluginComponentKind.BACKEND);
        assertThrows(IllegalArgumentException.class,
                () -> new ScriptArtifact("lua", artifact(target), backend, Optional.empty()));
    }

    @Test
    public void completionEffectMatrixRejectsEveryForbiddenPair() {
        for (DomainCompletion completion : DomainCompletion.values()) {
            for (ExternalEffectState effect : ExternalEffectState.values()) {
                boolean expected = legal(completion, effect);
                if (expected) {
                    new BackendRunReport(completion, effect, List.of(), emptyOutputs());
                } else {
                    assertThrows(IllegalArgumentException.class,
                            () -> new BackendRunReport(completion, effect, List.of(), emptyOutputs()));
                }
            }
        }
    }

    @Test
    public void providerAndMessageContractsFailClosed() {
        assertThrows(IllegalArgumentException.class,
                () -> new PluginMessageRef("ns", "key",
                        Map.of("nested", PluginValue.ofList(List.of()))));
        assertThrows(IllegalArgumentException.class,
                () -> new ContractVersionRange(1, 3, 2));
        assertThrows(IllegalArgumentException.class,
                () -> new Sha256("AA".repeat(32)));
    }

    @Test
    public void stableCodesUseCanonicalManifestIdentifierGrammar() {
        assertEquals("A" + "x".repeat(127),
                ApiValidation.manifestId("A" + "x".repeat(127), "value"));
        for (String invalid : List.of("1value", "a:b", "a/b", "A" + "x".repeat(128))) {
            assertThrows(IllegalArgumentException.class,
                    () -> ApiValidation.manifestId(invalid, "value"));
        }
    }

    @Test
    public void verifiedWebBundleRetainsEntryPathAndExactDigest() {
        TargetVariant target = new TargetVariant(
                PluginPlatform.ANDROID, PluginArchitecture.ARM64,
                "arm64-v8a", "release", 28, false);
        ExactPackageRef exactPackage = new ExactPackageRef(
                new PackageReleaseRef(new StablePackageRef("publisher", "package"), 1),
                target, new Sha256("00".repeat(32)));
        ExactComponentRef custom = new ExactComponentRef(
                exactPackage, "custom", PluginComponentKind.CUSTOM_EXECUTOR);
        Sha256 digest = new Sha256("11".repeat(32));
        PluginArtifactHandle bundle = artifact(new PluginArtifactDescriptor(
                "web-bundle", target, "bundle", digest,
                new PluginProvenance(ProvenanceKind.IMPORTED, exactPackage, Optional.empty())));

        VerifiedWebBundleRef verified = new VerifiedWebBundleRef(
                bundle, "ui/nested/index.html", digest);
        ScriptArtifact script = new ScriptArtifact(
                "lua", bundle, custom, Optional.of(verified));
        assertEquals("ui/nested/index.html", script.verifiedWebBundle().orElseThrow().entryPath());
        assertEquals(digest, script.verifiedWebBundle().orElseThrow().sha256());
        assertThrows(IllegalArgumentException.class,
                () -> new VerifiedWebBundleRef(bundle, "../index.html", digest));
        assertThrows(IllegalArgumentException.class,
                () -> new VerifiedWebBundleRef(bundle, "/index.html", digest));
        assertThrows(IllegalArgumentException.class,
                () -> new VerifiedWebBundleRef(bundle, "index.html", new Sha256("22".repeat(32))));
    }

    private static boolean legal(DomainCompletion completion, ExternalEffectState effect) {
        return switch (completion) {
            case COMPLETED -> effect != ExternalEffectState.UNKNOWN;
            case REFUSED -> effect == ExternalEffectState.NONE;
            case FAILED, CANCELLED -> effect != ExternalEffectState.APPLIED;
            case UNKNOWN -> effect == ExternalEffectState.HELD || effect == ExternalEffectState.UNKNOWN;
        };
    }

    private static PublishedOutputSet emptyOutputs() {
        return new PublishedOutputSet(Map.of(), Map.of());
    }

    private static PluginDocumentHandle document(String id) {
        return new PluginDocumentHandle() {
            @Override public PluginDocumentDescriptor descriptor() { return null; }
            @Override public java.io.InputStream openStream() { return null; }
            @Override public String toString() { return id; }
        };
    }

    private static PluginArtifactHandle artifact(TargetVariant target) {
        ExactPackageRef producer = new ExactPackageRef(
                new PackageReleaseRef(new StablePackageRef("publisher", "package"), 1),
                target, new Sha256("00".repeat(32)));
        return artifact(new PluginArtifactDescriptor(
                "artifact", target, "artifact", new Sha256("11".repeat(32)),
                new PluginProvenance(ProvenanceKind.IMPORTED, producer, Optional.empty())));
    }

    private static PluginArtifactHandle artifact(PluginArtifactDescriptor descriptor) {
        return new PluginArtifactHandle() {
            @Override public PluginArtifactDescriptor descriptor() { return descriptor; }
            @Override public java.io.InputStream openStream() { return null; }
            @Override public MaterializedArtifactLease materializeReadOnly() { return null; }
        };
    }
}
