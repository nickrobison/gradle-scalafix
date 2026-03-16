package io.github.cosmicsilence.scalafix

import org.gradle.api.DefaultTask
import org.gradle.api.artifacts.ConfigurationContainer
import org.gradle.api.artifacts.dsl.DependencyHandler
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileCollection
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.scala.ScalaCompile

import javax.inject.Inject

/** Configures the SemanticDB compiler plugin during the execution phase to avoid resolving dependencies too early. */
abstract class ConfigSemanticDbTask extends DefaultTask {

    @Input
    abstract Property<String> getSourceSetName()

    @Input
    abstract Property<String> getScalaVersion()

    @Input
    @Optional
    String semanticDbVersion

    @Internal
    abstract Property<ScalaCompile> getCompileTask()

    @Internal
    abstract DirectoryProperty getProjectDirectory()

    @Inject
    abstract DependencyHandler getDependencies()

    @Inject
    abstract ConfigurationContainer getConfigurations()

    @TaskAction
    void run() {
        def scalaCompile = compileTask.get()
        if (isScala3()) {
            // It's currently not possible to set `-sourceroot` in a fully cache-friendly way (see comment below):
            // https://github.com/gradle/gradle/issues/27161
            addCompilerOptions(scalaCompile, ['-Xsemanticdb', '-sourceroot', projectDirectory.get().asFile.absolutePath])
        } else {
            def maybeSemanticDbVersion = java.util.Optional.ofNullable(semanticDbVersion)
            addCompilerPlugin(scalaCompile, ScalafixProps.getSemanticDbArtifactCoordinates(scalaVersion.get(), maybeSemanticDbVersion))
            // Setting `sourceroot` to the project's absolute path is problematic for large code bases that require
            // aggressive caching: any difference in compiler options between machines forces Gradle to recompile,
            // rather than to download existing compiled artifacts. For that reason, `sourceroot` is set relative
            // to `targetroot`. For more context, see: https://github.com/scalameta/scalameta/issues/2515
            def outputDir = scalaCompile.hasProperty('destinationDirectory')
                    ? scalaCompile.destinationDirectory.asFile.get()
                    : scalaCompile.destinationDir
            def relSourceRoot = outputDir.toPath().relativize(projectDirectory.get().asFile.toPath())
            addCompilerOptions(scalaCompile, ['-Yrangepos', '-P:semanticdb:sourceroot:targetroot:' + relSourceRoot])
        }
    }

    private boolean isScala3() {
        return scalaVersion.getOrNull()?.startsWith('3.')
    }

    private static List<String> getCompilerOptions(ScalaCompile compileTask) {
        return compileTask.scalaCompileOptions.additionalParameters ?: []
    }

    private static void addCompilerOptions(ScalaCompile compileTask, List<String> opts) {
        compileTask.scalaCompileOptions.additionalParameters = getCompilerOptions(compileTask) + opts
    }

    private void addCompilerPlugin(ScalaCompile compileTask, String pluginCoordinates) {
        def dependency = dependencies.create(pluginCoordinates)
        def configuration = configurations.detachedConfiguration(dependency).setTransitive(false)

        if (compileTask.hasProperty('scalaCompilerPlugins')) {
            compileTask.scalaCompilerPlugins = (compileTask.scalaCompilerPlugins ?: emptyFileCollection()) + configuration
        } else {
            addCompilerOptions(compileTask, ['-Xplugin:' + configuration.asPath])
        }
    }

    private FileCollection emptyFileCollection() {
        return getObjects().fileCollection()
    }

    @Inject
    protected abstract org.gradle.api.model.ObjectFactory getObjects()
}
