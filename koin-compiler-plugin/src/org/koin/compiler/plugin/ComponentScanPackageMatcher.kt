package org.koin.compiler.plugin

/**
 * Matches package names against `@ComponentScan` values, using the glob rules in its KDoc.
 * Unlike koin-ksp-compiler, a value never matches a sibling package such as `com.examplex` (#107).
 */
internal object ComponentScanPackageMatcher {

    fun matchesAny(packageName: String, scanPackages: Collection<String>): Boolean {
        if (scanPackages !is List<String>) return scanPackages.any { matches(packageName, it) }
        var i = 0
        while (i < scanPackages.size && !matches(packageName, scanPackages[i])) i++
        return i < scanPackages.size
    }

    fun matches(packageName: String, scanPackage: String): Boolean =
        if (scanPackage.indexOf('*') >= 0) {
            globMatches(scanPackage, 0, packageName, 0)
        } else {
            packageName.startsWith(scanPackage) &&
                (packageName.length == scanPackage.length || packageName[scanPackage.length] == '.')
        }

    // `*` spans one segment, `**` spans any text, and `name**` adds an optional `.subpackage` tail.
    private fun globMatches(glob: String, globStart: Int, pkg: String, pkgStart: Int): Boolean {
        var g = globStart
        var p = pkgStart
        while (g < glob.length && glob[g] != '*' && pkg.getOrNull(p) == glob[g]) {
            g++
            p++
        }
        return when {
            g == glob.length -> p == pkg.length
            glob[g] != '*' -> false
            g + 1 < glob.length && glob[g + 1] == '*' -> doubleStarMatches(glob, g, pkg, p)
            else -> singleStarMatches(glob, g + 1, pkg, p)
        }
    }

    private fun singleStarMatches(glob: String, next: Int, pkg: String, p: Int): Boolean {
        val dot = pkg.indexOf('.', p)
        val segmentEnd = if (dot < 0) pkg.length else dot
        return (p..segmentEnd).any { globMatches(glob, next, pkg, it) }
    }

    private fun doubleStarMatches(glob: String, star: Int, pkg: String, p: Int): Boolean {
        val next = star + 2
        val followsSegmentName = star > 0 && glob[star - 1] != '.'
        val endsSegment = next == glob.length || glob[next] == '.'
        return if (followsSegmentName && endsSegment) {
            globMatches(glob, next, pkg, p) ||
                (p < pkg.length && pkg[p] == '.' && (p + 1..pkg.length).any { globMatches(glob, next, pkg, it) })
        } else {
            (p..pkg.length).any { globMatches(glob, next, pkg, it) }
        }
    }
}
