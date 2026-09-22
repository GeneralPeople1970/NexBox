package com.nexbox.app.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 文案覆盖度回归。
 *
 * 漏一条翻译既不会编译失败，也不会崩溃——它会静默回退到英文，于是中文界面里混进一句
 * 英文。这类问题只有人肉逐屏看才发现得了，而 zh-rTW 此前就漏了 57 条（应用列表权限、
 * 地图图源、模块管理、开源许可整整一页）。这组用例把它变成构建期就能发现的问题。
 */
class StringResourceParityTest {

    private val resDir: File = listOf(File("src/main/res"), File("app/src/main/res"))
        .firstOrNull { it.isDirectory }
        ?: error("找不到 res 目录；测试的工作目录是 ${File(".").absolutePath}")

    private val locales = listOf("values-zh-rCN", "values-zh-rTW")

    private val defaultFiles: List<File> =
        resDir.resolve("values").listFiles { f -> f.isFile && f.extension == "xml" }?.sorted().orEmpty()

    private fun keysIn(file: File): Set<String> =
        Regex("<string\\s+name=\"([^\"]+)\"").findAll(file.readText())
            .map { it.groupValues[1] }.toSet()

    @Test
    fun everyDefaultStringIsTranslatedInEveryLocale() {
        val missing = mutableListOf<String>()
        for (default in defaultFiles) {
            val defaultKeys = keysIn(default)
            for (locale in locales) {
                val localized = resDir.resolve(locale).resolve(default.name)
                val localizedKeys = if (localized.isFile) keysIn(localized) else emptySet()
                (defaultKeys - localizedKeys).sorted().forEach { missing += "$locale/${default.name}: $it" }
            }
        }
        assertTrue("以下文案缺少翻译，界面会回退成英文：\n" + missing.joinToString("\n"), missing.isEmpty())
    }

    @Test
    fun noLocaleDefinesAKeyTheDefaultDoesNot() {
        // 键名抄错（galery / permssion）不会报错，只会多出一条永远读不到的死字符串。
        val extra = mutableListOf<String>()
        for (default in defaultFiles) {
            val defaultKeys = keysIn(default)
            for (locale in locales) {
                val localized = resDir.resolve(locale).resolve(default.name)
                if (!localized.isFile) continue
                (keysIn(localized) - defaultKeys).sorted().forEach { extra += "$locale/${default.name}: $it" }
            }
        }
        assertTrue("以下键在默认 values/ 中不存在，只会在本地化文件里成为死字符串：\n" + extra.joinToString("\n"), extra.isEmpty())
    }

    @Test
    fun everyStringIsReferencedFromSource() {
        // 反向检查：删掉调用点后留下的孤儿字符串会一直躺在资源里，看起来像还有人在用。
        val allKeys = defaultFiles.flatMap { keysIn(it) }.toSet()
        val sourceText = listOf("src/main", "app/src/main")
            .map(::File).first { it.isDirectory }
            .walkTopDown()
            .filter { it.isFile && it.extension in setOf("kt", "java", "xml") }
            .joinToString("\n") { it.readText() }

        val referenced = buildSet {
            Regex("R\\.string\\.([A-Za-z0-9_]+)").findAll(sourceText).forEach { add(it.groupValues[1]) }
            Regex("@string/([A-Za-z0-9_]+)").findAll(sourceText).forEach { add(it.groupValues[1]) }
        }
        val orphans = (allKeys - referenced).sorted()
        assertTrue("以下字符串没有任何调用点，应从资源中删除：\n" + orphans.joinToString("\n"), orphans.isEmpty())
    }
}
