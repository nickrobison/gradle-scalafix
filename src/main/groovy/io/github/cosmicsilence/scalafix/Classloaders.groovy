package io.github.cosmicsilence.scalafix

import org.gradle.api.artifacts.ConfigurationContainer
import org.gradle.api.artifacts.dsl.DependencyHandler
import org.gradle.api.file.FileCollection
import org.gradle.api.logging.Logger
import org.gradle.api.logging.Logging
import scalafix.interfaces.Scalafix
import scalafix.internal.interfaces.ScalafixInterfacesClassloader

import java.util.concurrent.ConcurrentHashMap

abstract class Classloaders {

    private static final Logger logger = Logging.getLogger(Classloaders)
    private static final ConcurrentHashMap<Object, ClassLoader> cache = new ConcurrentHashMap<>()

    private Classloaders() {}

    static ClassLoader forScalafixCli(DependencyHandler dependencyHandler, ConfigurationContainer configurations, String scalafixCliCoordinates) {
        return cache.computeIfAbsent(scalafixCliCoordinates, {
            logger.debug("Creating classloader for '${scalafixCliCoordinates}'")
            def cliDependency = dependencyHandler.create(scalafixCliCoordinates)
            def cliConfiguration = configurations.detachedConfiguration(cliDependency)
            def parentClassloader = new ScalafixInterfacesClassloader(Scalafix.class.classLoader)
            classloaderFrom(cliConfiguration, parentClassloader)
        })
    }

    static URLClassLoader forExternalRules(FileCollection rulesClasspath, ClassLoader scalafixCliClassloader) {
        // No cache in this case as rules can be loaded from a subproject or source set under the same project.
        // There is no guarantee that rules would not be modified between executions.
        def jarFiles = rulesClasspath.collect { it.toURI().toURL() }.toArray(new URL[0])
        return new URLClassLoader(jarFiles, scalafixCliClassloader)
    }

    private static URLClassLoader classloaderFrom(Iterable<File> files, ClassLoader parent) {
        def jarFiles = files.collect { it.toURI().toURL() }.toArray(new URL[0])
        return new URLClassLoader(jarFiles, parent)
    }
}
