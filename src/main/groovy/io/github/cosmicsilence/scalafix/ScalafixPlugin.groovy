package io.github.cosmicsilence.scalafix

import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.Configuration
import org.gradle.api.plugins.scala.ScalaPlugin
import org.gradle.api.provider.Property
import org.gradle.api.tasks.SourceSet
import scalafix.interfaces.ScalafixMainMode

import static scalafix.interfaces.ScalafixMainMode.CHECK
import static scalafix.interfaces.ScalafixMainMode.IN_PLACE

/** Gradle plugin for running Scalafix */
class ScalafixPlugin implements Plugin<Project> {

    static final String EXT_RULES_CONFIGURATION = "scalafix"
    private static final String EXTENSION = "scalafix"
    private static final String TASK_GROUP = "scalafix"
    private static final String FIX_TASK = "scalafix"
    private static final String CHECK_TASK = "checkScalafix"
    private static final String SEMANTIC_DB_TASK = "configSemanticDB"
    private static final String RULES_PROPERTY = "scalafix.rules"

    @Override
    void apply(Project project) {
        def extension = project.extensions.create(EXTENSION, ScalafixExtension, project)
        def configuration = project.configurations.create(EXT_RULES_CONFIGURATION, { Configuration cfg ->
            cfg.description = "Dependencies containing external Scalafix rules"
        })

        project.afterEvaluate {
            if (!project.plugins.hasPlugin(ScalaPlugin)) {
                throw new GradleException("The 'scala' plugin must be applied")
            }

            configureTasks(project, extension, configuration)
        }
    }

    private void configureTasks(Project project, ScalafixExtension extension, Configuration configuration) {
        def fixTask = project.tasks.register(FIX_TASK, {
            it.group = TASK_GROUP
            it.description = 'Runs Scalafix on Scala sources'
        })
        def checkTask = project.tasks.register(CHECK_TASK, {
            it.group = TASK_GROUP
            it.description = "Fails if running Scalafix produces a diff or a linter error message. Won't write to files"
        })
        project.tasks.named('check').configure { it.dependsOn checkTask }

        project.sourceSets.each { SourceSet ss ->
            if (!ScalaSourceSet.isScalaSourceSet(project, ss) || extension.ignoreSourceSets.get().contains(ss.name)) return

            def scalaSourceSet = new ScalaSourceSet(project, ss)
            def configureSemanticDb = project.objects.property(Boolean)
            def semanticDbTaskName = SEMANTIC_DB_TASK + ss.name.capitalize()
            def semanticDbTask = project.tasks.register(semanticDbTaskName, ConfigSemanticDbTask, {
                it.group = TASK_GROUP
                it.description = "Configures the SemanticDB Scala compiler for '${ss.name}'"
                it.scalaVersion.set(project.provider({ resolveScalaVersion(scalaSourceSet) }))
                it.semanticDbVersion = extension.semanticdb.version.orNull
                it.sourceSetName.set(scalaSourceSet.name)
                it.compileTask.set(scalaSourceSet.getCompileTask())
                it.projectDirectory.set(project.layout.projectDirectory)
                it.onlyIf { configureSemanticDb.getOrElse(false) }
            })
            scalaSourceSet.getCompileTask().dependsOn semanticDbTask
            def scalafixTaskName = configureScalafixTaskForSourceSet(project, scalaSourceSet, IN_PLACE, fixTask.name, extension, configuration, configureSemanticDb)
            def checkScalafixTaskName = configureScalafixTaskForSourceSet(project, scalaSourceSet, CHECK, checkTask.name, extension, configuration, configureSemanticDb)
            fixTask.configure { it.dependsOn scalafixTaskName }
            checkTask.configure { it.dependsOn checkScalafixTaskName }
        }
    }

    private String configureScalafixTaskForSourceSet(Project project,
                                                      ScalaSourceSet sourceSet,
                                                      ScalafixMainMode taskMode,
                                                      String parentTaskName,
                                                      ScalafixExtension extension,
                                                      Configuration extRulesConfiguration,
                                                      Property<Boolean> configureSemanticDb) {

        def taskName = parentTaskName + sourceSet.getName().capitalize()
        project.tasks.register(taskName, ScalafixTask, {
            it.group = TASK_GROUP
            it.sourceRoot = project.projectDir.path
            it.source = sourceSet.getScalaSources().matching {
                include(extension.includes.get())
                exclude(extension.excludes.get())
            }
            it.configFile = extension.configFile
            it.rules.set(project.provider({
                String prop = project.findProperty(RULES_PROPERTY) ?: ''
                prop.split('\\s*,\\s*').findAll { !it.empty }.toList()
            }))
            it.mode = taskMode
            it.scalaVersion.set(project.provider({ resolveScalaVersion(sourceSet) }))
            it.classpath.set(project.provider({ sourceSet.getFullClasspath().collect { it.path } }))
            it.compileOptions.set(project.provider({ sourceSet.getCompilerOptions() }))
            it.semanticDbConfigured = extension.semanticdb.autoConfigure.get()
            it.externalRulesClasspath.from(extRulesConfiguration)
            it.dependsOn extRulesConfiguration

            if (extension.semanticdb.autoConfigure.get()) {
                // Auto-configures the SemanticDB compiler plugin and triggers compilation only if the Scalafix
                // task gets configured (meaning it will run).
                configureSemanticDb.set(true)
                it.dependsOn sourceSet.getCompileTask()
            }
        })

        return taskName
    }

    private static String resolveScalaVersion(ScalaSourceSet sourceSet) {
        sourceSet.getScalaVersion().orElseThrow {
            new GradleException("Unable to detect the Scala version for the '${sourceSet.getName()}' source set. Please " +
                    "ensure it declares dependency to scala-library or consider adding it to 'ignoreSourceSets'")
        }
    }
}
