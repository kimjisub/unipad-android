package com.kimjisub.launchpad.basefeatures

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.runner.Description
import org.junit.runner.Runner
import org.junit.runner.manipulation.Filter
import org.junit.runner.manipulation.Filterable
import org.junit.runner.notification.RunNotifier

@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class RequiresPlatformLocales

/** Reports unavailable platform-locale checks as ignored before setup, preserving JUnit results.
 * Orchestrated assumptions are otherwise written as failures by the connected XML reporter.
 */
class PlatformLocaleRunner(private val testClass: Class<*>) : Runner(), Filterable {
    private val delegate = AndroidJUnit4(testClass)

    override fun getDescription(): Description = delegate.description

    override fun filter(filter: Filter) = delegate.filter(filter)

    override fun run(notifier: RunNotifier) {
        if (Build.VERSION.SDK_INT >= 33) {
            delegate.run(notifier)
            return
        }
        val ignored = description.children.filter {
            testClass.isAnnotationPresent(RequiresPlatformLocales::class.java) ||
                it.getAnnotation(RequiresPlatformLocales::class.java) != null
        }
        ignored.forEach(notifier::fireTestIgnored)
        if (ignored.size == description.children.size) return
        if (ignored.isNotEmpty()) delegate.filter(object : Filter() {
            override fun describe() = "Checks supported without platform per-app locales"
            override fun shouldRun(test: Description) = test !in ignored
        })
        delegate.run(notifier)
    }
}
