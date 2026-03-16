package io.github.cosmicsilence.scalafix

import io.github.cosmicsilence.compat.GradleCompat
import org.gradle.api.GradleException
import org.gradle.api.artifacts.ConfigurationContainer
import org.gradle.api.artifacts.dsl.DependencyHandler
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.logging.Logger
import org.gradle.api.logging.Logging
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.*
import scalafix.interfaces.Scalafix
import scalafix.interfaces.ScalafixMainMode
import scalafix.interfaces.ScalafixRule

import javax.inject.Inject
import java.nio.file.Paths

abstract class ScalafixTask extends SourceTask {

    private static final Logger logger = Logging.getLogger(ScalafixTask)

    @InputFile
    @Optional
    final RegularFileProperty configFile = GradleCompat.fileProperty(project)

    @Input
    @Optional
    final ListProperty<String> rules = project.objects.listProperty(String)

    @Input
    ScalafixMainMode mode

    @Input
    final Property<String> scalaVersion = project.objects.property(String)

    @Input
    @Optional
    final ListProperty<String> compileOptions = project.objects.listProperty(String)

    @Input
    @Optional
    final ListProperty<String> classpath = project.objects.listProperty(String)

    @Input
    String sourceRoot

    @Internal
    Boolean semanticDbConfigured

    @InputFiles
    abstract ConfigurableFileCollection getExternalRulesClasspath()

    @Inject
    abstract DependencyHandler getDependencies()

    @Inject
    abstract ConfigurationContainer getConfigurations()

    @TaskAction
    void run() {
        def sourcePaths = source.collect { it.toPath() }
        def configFilePath = java.util.Optional.ofNullable(configFile.orNull).map { it.asFile.toPath() }
        def scalafixCliCoordinates = ScalafixProps.getScalafixCliArtifactCoordinates(scalaVersion.get())

        logger.info(
                """Running Scalafix with the following arguments:
              | - Mode: ${mode}
              | - Config file: ${configFilePath}
              | - Scalafix cli artifact: ${scalafixCliCoordinates}
              | - External rules classpath: ${externalRulesClasspath.asPath}
              | - Rules: ${rules.orNull}
              | - Scala version: ${scalaVersion.get()}
              | - Scalac options: ${compileOptions.orNull}
              | - Source root: ${sourceRoot}
              | - Sources: ${sourcePaths}
              | - Classpath: ${classpath.orNull}
              |""".stripMargin())

        def scalafixClassloader = Classloaders.forScalafixCli(dependencies, configurations, scalafixCliCoordinates)
        def externalRulesClassloader = Classloaders.forExternalRules(externalRulesClasspath, scalafixClassloader)
        def scalafixArgs = Scalafix.classloadInstance(scalafixClassloader)
                .newArguments()
                .withMode(mode)
                .withConfig(configFilePath)
                .withRules(rules.getOrElse([]))
                .withSourceroot(Paths.get(sourceRoot))
                .withPaths(sourcePaths)
                .withToolClasspath(externalRulesClassloader)
                .withClasspath(classpath.getOrElse([]).collect { Paths.get(it) })
                .withScalaVersion(scalaVersion.get())
                .withScalacOptions(compileOptions.getOrElse([]))

        logger.info(
                """Scalafix rules:
              | - Available: ${scalafixArgs.availableRules().collect { it.name() }}
              | - That will run: ${scalafixArgs.rulesThatWillRun().collect { it.name() }}
              |""".stripMargin())

        if (!scalafixArgs.rulesThatWillRun().empty) {
            assertSemanticDbIsConfigured(scalafixArgs.rulesThatWillRun())

            logger.quiet("Running Scalafix on ${sourcePaths.size} Scala source file(s)")
            def errors = scalafixArgs.run()
            if (errors.size() > 0) throw new ScalafixFailed(errors)
        } else {
            logger.warn("No Scalafix rules to run")
        }
    }

    private void assertSemanticDbIsConfigured(List<ScalafixRule> rulesThatWillRun) {
        def semanticRules = rulesThatWillRun.findAll { it.kind().isSemantic() }

        if (!semanticRules.empty && !semanticDbConfigured) {
            def ruleNames = semanticRules.collect { it.name() }.join(", ")
            throw new GradleException("SemanticDB is required to run semantic rules such as $ruleNames. " +
                    "To fix this problem, please enable 'semanticdb.autoConfigure' in the plugin extension")
        }
    }
}
