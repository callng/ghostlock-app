package com.ghostlock.plugin.api.v2;

public record ExactProviderBinding(
        ExactComponentRef provider,
        StableComponentRef parent,
        String slotId,
        String contractId,
        ContractVersion contractVersion,
        long catalogGeneration,
        long providerRevision,
        PublishedOutputSet physicalOutputs) {
    public ExactProviderBinding {
        provider = ApiValidation.nonNull(provider, "provider");
        parent = ApiValidation.nonNull(parent, "parent");
        slotId = ApiValidation.stableCode(slotId, "slotId");
        contractId = ApiValidation.stableCode(contractId, "contractId");
        contractVersion = ApiValidation.nonNull(contractVersion, "contractVersion");
        physicalOutputs = ApiValidation.nonNull(physicalOutputs, "physicalOutputs");
        if (provider.kind() != PluginComponentKind.BACKEND_PROVIDER) {
            throw new IllegalArgumentException("provider must identify a BACKEND_PROVIDER component");
        }
        if (catalogGeneration < 0 || providerRevision < 0) {
            throw new IllegalArgumentException("generation and revision must be nonnegative");
        }
    }
}
