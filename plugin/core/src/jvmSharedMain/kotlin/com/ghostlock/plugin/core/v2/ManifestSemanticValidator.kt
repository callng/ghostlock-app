package com.ghostlock.plugin.core.v2

internal object ManifestSemanticValidator {
    private val corePoints = setOf(
        "ghostlock.backend",
        "ghostlock.preparationTool",
        "ghostlock.extractor",
        "ghostlock.customExecutor",
        "ghostlock.configurationType",
        "ghostlock.configurationImporter",
        "ghostlock.configurationExporter",
        "ghostlock.configurationResource",
        "ghostlock.artifactResource",
        "ghostlock.operationSurface",
    )

    fun validate(manifest: PluginPackageManifestV2) {
        require(manifest.format == ContractVersionModel(2, 0)) { "manifest format must be 2.0" }
        require(manifest.hostApi.major == 2) { "host API major must be 2" }
        manifest.hostApi.maxMinor?.let { maximum ->
            require(manifest.hostApi.minMinor <= maximum) {
                "hostApi minMinor must not exceed maxMinor"
            }
        }
        validateTarget(manifest.target, "target")
        require(manifest.main.loading == ModuleLoadingModel.REQUIRED) {
            "main module must use REQUIRED loading"
        }

        val files = manifest.files.associateUnique(FileModel::path, "file path")
        require("manifest.json" !in files) { "manifest.json must not be declared in files" }
        val modules = manifest.modules.associateUnique(ModuleModel::id, "module id")
        val extensionPoints = manifest.modules.flatMap { module ->
            module.extensionPoints.map { point -> point.id to (module to point) }
        }.associateUnique(Pair<String, Pair<ModuleModel, ExtensionPointModel>>::first, "extension point id")
            .mapValues { it.value.second }
        val extensions = manifest.modules.flatMap { module ->
            module.extensions.map { extension -> (extension.point to extension.id) to (module to extension) }
        }.associateUnique(
            Pair<Pair<String, String>, Pair<ModuleModel, ExtensionModel>>::first,
            "extension identity",
        ).mapValues { it.value.second }
        manifest.modules.flatMap(ModuleModel::stateComponents)
            .associateUnique(StateComponentModel::id, "state component id")
        manifest.modules.flatMap(ModuleModel::resources)
            .associateUnique(ResourceModel::id, "resource id")
        manifest.modules.flatMap(ModuleModel::nativeLibraries)
            .associateUnique(NativeLibraryModel::logicalName, "native logical name")
        manifest.modules.flatMap(ModuleModel::i18n)
            .associateUnique(I18nBundleModel::namespace, "i18n namespace")

        manifest.modules.forEach { module ->
            validateModule(
                manifest = manifest,
                module = module,
                files = files,
                modules = modules,
            )
        }
        validateLocalDependencyGraph(manifest, modules)
        validateExtensionPointReferences(manifest, modules, extensionPoints)
        validateCoreExtensions(manifest, modules, extensions)
        validateFileOwnership(manifest, files)
    }

    private fun validateModule(
        manifest: PluginPackageManifestV2,
        module: ModuleModel,
        files: Map<String, FileModel>,
        modules: Map<String, ModuleModel>,
    ) {
        module.target?.let { target ->
            validateTarget(target, "module ${module.id} target")
            require(targetCompatible(manifest.target, target)) {
                "module ${module.id} target is incompatible with package target"
            }
        }
        module.dependencies.associateUnique({ it.pluginId to it.moduleId }, "module dependency")
        module.dependencies.forEach { dependency ->
            dependency.version.maxVersionCode?.let { maximum ->
                require(dependency.version.minVersionCode <= maximum) {
                    "dependency minVersionCode must not exceed maxVersionCode"
                }
            }
            if (dependency.pluginId == manifest.plugin.id) {
                val dependencyModule = requireNotNull(dependency.moduleId) {
                    "same-plugin dependency must name a module"
                }
                require(dependencyModule in modules) {
                    "same-plugin dependency references missing module $dependencyModule"
                }
                require(dependencyModule != module.id) { "module cannot depend on itself" }
                require(manifest.plugin.versionCode in dependency.version) {
                    "same-plugin dependency version does not include this package"
                }
            }
        }

        module.codeRoots.unique("code root").forEach { path ->
            require(path in files) { "module ${module.id} code root references missing file $path" }
        }
        module.extensionPoints.forEach { point ->
            require((point.interfaceClass == null) != (point.beanClass == null)) {
                "extension point ${point.id} must declare exactly one interfaceClass or beanClass"
            }
        }
        module.services.associateUnique(ServiceModel::interfaceClass, "service interface")
        module.nativeLibraries.forEach { library ->
            require(library.path in files) {
                "native library ${library.logicalName} references missing file ${library.path}"
            }
            require(library.platform == PlatformModel.ANDROID || library.platform == PlatformModel.DESKTOP_LINUX) {
                "native library ${library.logicalName} uses an unsupported platform ${library.platform}"
            }
            require(library.platform == manifest.target.platform) {
                "native library ${library.logicalName} platform differs from package target"
            }
            require(library.architecture == manifest.target.architecture) {
                "native library ${library.logicalName} architecture differs from package target"
            }
            val expectedClass = when (library.architecture) {
                ArchitectureModel.ARM64, ArchitectureModel.X86_64 -> 64
                ArchitectureModel.ARMV7, ArchitectureModel.X86 -> 32
                ArchitectureModel.UNIVERSAL -> fail("native library cannot target UNIVERSAL")
            }
            library.elfClass?.let {
                require(it == expectedClass) {
                    "native library ${library.logicalName} ELF class differs from architecture"
                }
            }
            val expectedMachine = when (library.architecture) {
                ArchitectureModel.ARM64 -> 183
                ArchitectureModel.ARMV7 -> 40
                ArchitectureModel.X86 -> 3
                ArchitectureModel.X86_64 -> 62
                ArchitectureModel.UNIVERSAL -> fail("native library cannot target UNIVERSAL")
            }
            library.elfMachine?.let {
                require(it == expectedMachine) {
                    "native library ${library.logicalName} ELF machine differs from architecture"
                }
            }
        }
        module.resources.forEach { resource ->
            require(resource.path in files) {
                "resource ${resource.id} references missing file ${resource.path}"
            }
        }
        module.i18n.forEach { bundle ->
            require(bundle.path in files) {
                "i18n ${bundle.namespace} references missing file ${bundle.path}"
            }
        }
    }

    private fun validateExtensionPointReferences(
        manifest: PluginPackageManifestV2,
        modules: Map<String, ModuleModel>,
        extensionPoints: Map<String, Pair<ModuleModel, ExtensionPointModel>>,
    ) {
        manifest.modules.forEach { module ->
            module.extensions.filter { it.point !in corePoints }.forEach { extension ->
                val localOwner = extensionPoints[extension.point]?.first
                if (localOwner != null) {
                    requireModuleVisible(manifest, modules, module, localOwner, "extension point ${extension.point}")
                } else {
                    require(!extension.point.startsWith("${manifest.plugin.id}.")) {
                        "extension ${extension.id} references an undeclared same-plugin point ${extension.point}"
                    }
                    val externalOwner = visibleExternalPluginOwner(manifest, modules, module, extension.point)
                    requireNotNull(externalOwner) {
                        "extension ${extension.id} references external point ${extension.point} without a visible dependency"
                    }
                }
            }
        }
    }

    private fun validateCoreExtensions(
        manifest: PluginPackageManifestV2,
        modules: Map<String, ModuleModel>,
        extensions: Map<Pair<String, String>, Pair<ModuleModel, ExtensionModel>>,
    ) {
        val surfaces = linkedMapOf<OperationSurfaceIdModel, Pair<ModuleModel, OperationSurfaceBeanModel>>()
        manifest.modules.forEach { module ->
            module.extensions.forEach { extension ->
                when (val properties = extension.coreProperties) {
                    is OperationSurfaceBeanModel -> {
                        require(extension.implementationClass == null) {
                            "operation surface must not declare implementationClass"
                        }
                        require(properties.surfaceId.pluginId == manifest.plugin.id) {
                            "operation surface must be owned by the declaring plugin"
                        }
                        require(extension.id == properties.surfaceId.localId) {
                            "operation surface extension id must equal surface localId"
                        }
                        require(surfaces.put(properties.surfaceId, module to properties) == null) {
                            "duplicate operation surface ${properties.surfaceId}"
                        }
                        val matchingServices = module.services.filter {
                            it.interfaceClass == properties.serviceInterface &&
                                it.scope == ServiceScopeModel.RUN_SESSION
                        }
                        require(matchingServices.size == 1) {
                            "operation surface ${properties.surfaceId} must match exactly one RUN_SESSION service"
                        }
                        require(properties.descriptorResource.startsWith(OPERATION_DESCRIPTOR_PREFIX)) {
                            "operation descriptor resource must use $OPERATION_DESCRIPTOR_PREFIX"
                        }
                    }
                    is BackendExtensionBeanModel -> {
                        require(extension.implementationClass == null) {
                            "backend extension must not declare implementationClass"
                        }
                        require(properties.operationSurfaceIds.isNotEmpty()) {
                            "backend must reference at least one operation surface"
                        }
                        require(properties.operationSurfaceIds.size == properties.operationSurfaceIds.toSet().size) {
                            "backend operation surface ids must be unique"
                        }
                        require(properties.primaryRunOperation.surfaceId in properties.operationSurfaceIds) {
                            "backend primary operation must belong to a referenced surface"
                        }
                    }
                    is PreparationToolBeanModel,
                    is ExtractorBeanModel,
                    is CustomExecutorBeanModel,
                    -> require(extension.implementationClass == null) {
                        "${extension.point} must not declare implementationClass"
                    }
                    ConfigurationTypeBeanModel,
                    is ConfigurationExchangeBeanModel,
                    -> require(extension.implementationClass != null) {
                        "${extension.point} must declare implementationClass"
                    }
                    is ConfigurationResourceBeanModel,
                    is ArtifactResourceBeanModel,
                    -> require(extension.implementationClass == null) {
                        "${extension.point} must not declare implementationClass"
                    }
                    null -> Unit
                }
            }
        }

        manifest.modules.forEach { module -> module.extensions.forEach { extension ->
            when (val properties = extension.coreProperties) {
                is BackendExtensionBeanModel -> {
                    properties.operationSurfaceIds.forEach { surfaceId ->
                        if (surfaceId.pluginId == manifest.plugin.id) {
                            val owner = surfaces[surfaceId]?.first
                            requireNotNull(owner) {
                                "backend references missing operation surface $surfaceId"
                            }
                            requireModuleVisible(manifest, modules, module, owner, "backend operation surface $surfaceId")
                        } else {
                            requireExternalDependencyVisible(
                                manifest,
                                modules,
                                module,
                                surfaceId.pluginId,
                                "backend operation surface",
                            )
                        }
                    }
                }
                is ExtractorBeanModel -> {
                    if (properties.operationSurfaceId.pluginId == manifest.plugin.id) {
                        val owner = surfaces[properties.operationSurfaceId]?.first
                        requireNotNull(owner) {
                            "extractor references missing operation surface ${properties.operationSurfaceId}"
                        }
                        requireModuleVisible(
                            manifest,
                            modules,
                            module,
                            owner,
                            "extractor operation surface ${properties.operationSurfaceId}",
                        )
                    } else {
                        requireExternalDependencyVisible(
                            manifest,
                            modules,
                            module,
                            properties.operationSurfaceId.pluginId,
                            "extractor operation surface",
                        )
                    }
                    val preparationOwner = extensions[
                        "ghostlock.preparationTool" to properties.preparationToolExtensionId
                    ]?.first
                    requireNotNull(preparationOwner) {
                        "extractor references missing preparation tool ${properties.preparationToolExtensionId}"
                    }
                    requireModuleVisible(
                        manifest,
                        modules,
                        module,
                        preparationOwner,
                        "preparation tool ${properties.preparationToolExtensionId}",
                    )
                }
                is ConfigurationExchangeBeanModel -> {
                    val typeId = properties.configurationTypeId
                    if (typeId.ownerPluginId == manifest.plugin.id) {
                        val owner = extensions["ghostlock.configurationType" to typeId.localId]?.first
                        requireNotNull(owner) { "configuration exchange references missing type $typeId" }
                        requireModuleVisible(manifest, modules, module, owner, "configuration type $typeId")
                    } else {
                        requireExternalDependencyVisible(
                            manifest,
                            modules,
                            module,
                            typeId.ownerPluginId,
                            "configuration type",
                        )
                    }
                }
                is ConfigurationResourceBeanModel -> {
                    require(module.resources.any { it.id == properties.resourceId }) {
                        "configuration resource references missing same-module resource ${properties.resourceId}"
                    }
                    requireConfigurationTypeVisible(
                        manifest,
                        modules,
                        extensions,
                        module,
                        properties.configurationTypeId,
                        "configuration resource",
                    )
                }
                is ArtifactResourceBeanModel -> {
                    require(module.resources.any { it.id == properties.resourceId }) {
                        "artifact resource references missing same-module resource ${properties.resourceId}"
                    }
                    require(STABLE_CODE.matches(properties.mediaType)) {
                        "artifact resource mediaType is not a stable code"
                    }
                }
                else -> Unit
            }
        } }
    }

    private fun requireConfigurationTypeVisible(
        manifest: PluginPackageManifestV2,
        modules: Map<String, ModuleModel>,
        extensions: Map<Pair<String, String>, Pair<ModuleModel, ExtensionModel>>,
        requester: ModuleModel,
        typeId: ConfigurationTypeIdModel,
        label: String,
    ) {
        if (typeId.ownerPluginId == manifest.plugin.id) {
            val owner = extensions["ghostlock.configurationType" to typeId.localId]?.first
            requireNotNull(owner) { "$label references missing type $typeId" }
            requireModuleVisible(manifest, modules, requester, owner, "configuration type $typeId")
        } else {
            requireExternalDependencyVisible(
                manifest,
                modules,
                requester,
                typeId.ownerPluginId,
                "configuration type",
            )
        }
    }

    private fun validateFileOwnership(
        manifest: PluginPackageManifestV2,
        files: Map<String, FileModel>,
    ) {
        val owners = linkedMapOf<String, MutableList<String>>()
        fun own(path: String, owner: String) {
            owners.getOrPut(path, ::mutableListOf).add(owner)
        }
        manifest.modules.forEach { module ->
            module.codeRoots.forEach { own(it, "${module.id}:codeRoot") }
            module.nativeLibraries.forEach { own(it.path, "${module.id}:native:${it.logicalName}") }
            module.resources.forEach { own(it.path, "${module.id}:resource:${it.id}") }
            module.i18n.forEach { own(it.path, "${module.id}:i18n:${it.namespace}") }
        }
        files.keys.forEach { path ->
            val pathOwners = owners[path].orEmpty()
            require(pathOwners.size == 1) {
                "file $path must have exactly one module owner; owners=$pathOwners"
            }
        }
        require(owners.keys.all(files::containsKey)) {
            "module declaration references a path absent from files"
        }
    }

    private fun validateLocalDependencyGraph(
        manifest: PluginPackageManifestV2,
        modules: Map<String, ModuleModel>,
    ) {
        val localEdges = modules.mapValues { (_, module) ->
            module.dependencies.filter { it.pluginId == manifest.plugin.id }
                .map { requireNotNull(it.moduleId) }
        }
        localEdges.forEach { (moduleId, dependencies) ->
            if (modules.getValue(moduleId).loading == ModuleLoadingModel.REQUIRED) {
                dependencies.forEach { dependencyId ->
                    require(modules.getValue(dependencyId).loading == ModuleLoadingModel.REQUIRED) {
                        "required module $moduleId cannot depend on optional module $dependencyId"
                    }
                }
            }
        }
        val visiting = mutableSetOf<String>()
        val visited = mutableSetOf<String>()
        fun visit(moduleId: String) {
            if (moduleId in visited) return
            require(visiting.add(moduleId)) { "local module dependency cycle includes $moduleId" }
            localEdges.getValue(moduleId).forEach(::visit)
            visiting.remove(moduleId)
            visited += moduleId
        }
        modules.keys.forEach(::visit)
    }

    private fun validateTarget(target: TargetModel, label: String) {
        if (target.platform == PlatformModel.UNIVERSAL) {
            require(target.architecture == ArchitectureModel.UNIVERSAL) {
                "$label UNIVERSAL platform requires UNIVERSAL architecture"
            }
        } else {
            require(target.architecture != ArchitectureModel.UNIVERSAL) {
                "$label executable platform requires a concrete architecture"
            }
        }
    }

    private fun targetCompatible(packageTarget: TargetModel, moduleTarget: TargetModel): Boolean =
        (moduleTarget.platform == PlatformModel.UNIVERSAL || moduleTarget.platform == packageTarget.platform) &&
            (
                moduleTarget.architecture == ArchitectureModel.UNIVERSAL ||
                    moduleTarget.architecture == packageTarget.architecture
                )

    private fun requireModuleVisible(
        manifest: PluginPackageManifestV2,
        modules: Map<String, ModuleModel>,
        declaringModule: ModuleModel,
        ownerModule: ModuleModel,
        label: String,
    ) {
        require(ownerModule.id in visibleLocalModules(manifest, modules, declaringModule)) {
            "module ${declaringModule.id} references $label in invisible module ${ownerModule.id}"
        }
    }

    private fun requireExternalDependencyVisible(
        manifest: PluginPackageManifestV2,
        modules: Map<String, ModuleModel>,
        declaringModule: ModuleModel,
        pluginId: String,
        label: String,
    ) {
        val visible = visibleLocalModules(manifest, modules, declaringModule)
        require(visible.any { moduleId ->
            modules.getValue(moduleId).dependencies.any { it.pluginId == pluginId }
        }) { "module ${declaringModule.id} $label references plugin $pluginId without a visible dependency" }
    }

    private fun visibleExternalPluginOwner(
        manifest: PluginPackageManifestV2,
        modules: Map<String, ModuleModel>,
        declaringModule: ModuleModel,
        pointId: String,
    ): String? {
        val owners = visibleLocalModules(manifest, modules, declaringModule)
            .flatMap { moduleId -> modules.getValue(moduleId).dependencies }
            .map(DependencyModel::pluginId)
            .distinct()
            .filter { pointId.startsWith("$it.") }
        return owners.singleOrNull()
    }

    private fun visibleLocalModules(
        manifest: PluginPackageManifestV2,
        modules: Map<String, ModuleModel>,
        declaringModule: ModuleModel,
    ): Set<String> {
        val visible = linkedSetOf<String>()
        val pending = ArrayDeque<String>()
        pending += declaringModule.id
        while (pending.isNotEmpty()) {
            val moduleId = pending.removeFirst()
            if (!visible.add(moduleId)) continue
            modules.getValue(moduleId).dependencies
                .filter { it.pluginId == manifest.plugin.id }
                .mapNotNull(DependencyModel::moduleId)
                .forEach(pending::addLast)
        }
        return visible
    }

    private fun <T, K> Iterable<T>.associateUnique(
        key: (T) -> K,
        label: String,
    ): Map<K, T> {
        val result = linkedMapOf<K, T>()
        forEach { value ->
            val identity = key(value)
            require(result.put(identity, value) == null) { "duplicate $label: $identity" }
        }
        return result
    }

    private fun <T> List<T>.unique(label: String): List<T> = also {
        require(size == toSet().size) { "duplicate $label" }
    }

    private operator fun PluginVersionRangeModel.contains(versionCode: Long): Boolean =
        versionCode >= minVersionCode && (maxVersionCode == null || versionCode <= maxVersionCode)

    private const val OPERATION_DESCRIPTOR_PREFIX = "META-INF/ghostlock/operation-descriptors/"
}

private val STABLE_CODE = Regex("[A-Za-z0-9][A-Za-z0-9._:/-]*")
