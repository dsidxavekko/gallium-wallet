package app.gallium.wallet.selfcheck

import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element

/** The exported launcher keeps an empty task affinity: no other app can slip its own screen into the wallet's task. */
class TaskAffinityTest {

    @Test
    fun theWalletTaskCannotBeJoinedByAnotherApp() {
        val manifest = Repo.find().file("app/src/main/AndroidManifest.xml")
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(manifest.text.byteInputStream())
        val android = "http://schemas.android.com/apk/res/android"
        val activities = doc.getElementsByTagName("activity")
        val main = (0 until activities.length).map { activities.item(it) as Element }
            .single { it.getAttributeNS(android, "name") == ".MainActivity" }
        assertEquals("", main.getAttributeNS(android, "taskAffinity"))
        assertEquals(true, main.hasAttributeNS(android, "taskAffinity"))
    }
}
