package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

class ExactHostIndexTest {
    @Test
    fun exactIndexKeepsTruePositivesAndRejectsMisses() {
        val file = File.createTempFile("blocked", ".hosts")
        val hosts = (1..200).map { "evil-$it.example" } + "phish.example"
        ExactHostIndex.writeSorted(file, hosts)
        val index = ExactHostIndex.open(file)
        assertThat(index).isNotNull()
        assertThat(index!!.listed("evil-1.example")).isEqualTo("evil-1.example")
        assertThat(index.listed("login.evil-1.example")).isEqualTo("evil-1.example")
        assertThat(index.listed("phish.example")).isEqualTo("phish.example")
        assertThat(index.listed("clean.example")).isNull()
        assertThat(index.listed("notevil-1.example")).isNull()
        file.delete()
    }
}
