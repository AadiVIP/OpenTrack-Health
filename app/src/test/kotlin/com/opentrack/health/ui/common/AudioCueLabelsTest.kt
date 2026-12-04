package com.opentrack.health.ui.common

import com.google.common.truth.Truth.assertThat
import com.opentrack.health.domain.model.AudioCuePresets
import org.junit.Test

/**
 * Guards the spoken-cue preset labels.
 *
 * The original bug was an integer division inside the label lambda, which collapsed 1 000 m and
 * 1 600 m into two identical "1 km" chips. The chips were selectable but indistinguishable, so
 * the only way to notice was to open Settings on a real device. These assertions run in a plain
 * JVM test instead.
 */
class AudioCueLabelsTest {

    private fun metricLabels(): List<String> =
        AudioCuePresets.metricDistancesMeters.map { UiFormat.cueDistance(it, imperial = false) }

    private fun imperialLabels(): List<String> =
        AudioCuePresets.imperialDistancesMeters.map { UiFormat.cueDistance(it, imperial = true) }

    @Test
    fun `metric distance cue labels are unique`() {
        val labels = metricLabels()
        assertThat(labels).hasSize(AudioCuePresets.metricDistancesMeters.size)
        assertThat(labels.toSet()).hasSize(labels.size)
    }

    @Test
    fun `imperial distance cue labels are unique`() {
        val labels = imperialLabels()
        assertThat(labels).hasSize(AudioCuePresets.imperialDistancesMeters.size)
        assertThat(labels.toSet()).hasSize(labels.size)
    }

    @Test
    fun `combined distance cue labels are unique`() {
        val labels = metricLabels() + imperialLabels()
        assertThat(labels.toSet()).hasSize(labels.size)
    }

    @Test
    fun `no distance cue label is blank or missing a unit`() {
        (metricLabels() + imperialLabels()).forEach { label ->
            assertThat(label.trim()).isNotEmpty()
            assertThat(label).matches("""\d+(\.\d+)? (m|km|mi)""")
        }
    }

    @Test
    fun `time cue labels are unique and non-empty`() {
        val labels = AudioCuePresets.intervalMinutes.map { UiFormat.cueMinutes(it) }
        assertThat(labels.toSet()).hasSize(labels.size)
        labels.forEach { label ->
            assertThat(label.trim()).isNotEmpty()
            assertThat(label).matches("""\d+ min""")
        }
    }

    @Test
    fun `metric presets render metres below a kilometre and kilometres above`() {
        assertThat(UiFormat.cueDistance(500, imperial = false)).isEqualTo("500 m")
        assertThat(UiFormat.cueDistance(1_000, imperial = false)).isEqualTo("1 km")
        assertThat(UiFormat.cueDistance(1_500, imperial = false)).isEqualTo("1.5 km")
        assertThat(UiFormat.cueDistance(2_000, imperial = false)).isEqualTo("2 km")
        assertThat(UiFormat.cueDistance(5_000, imperial = false)).isEqualTo("5 km")
    }

    @Test
    fun `imperial presets stay in fractional miles`() {
        assertThat(UiFormat.cueDistance(402, imperial = true)).isEqualTo("0.25 mi")
        assertThat(UiFormat.cueDistance(805, imperial = true)).isEqualTo("0.5 mi")
        assertThat(UiFormat.cueDistance(1_609, imperial = true)).isEqualTo("1 mi")
        assertThat(UiFormat.cueDistance(3_219, imperial = true)).isEqualTo("2 mi")
        assertThat(UiFormat.cueDistance(8_047, imperial = true)).isEqualTo("5 mi")
    }

    @Test
    fun `every preset list is non-empty and strictly increasing`() {
        listOf(
            AudioCuePresets.metricDistancesMeters,
            AudioCuePresets.imperialDistancesMeters,
            AudioCuePresets.intervalMinutes,
        ).forEach { presets ->
            assertThat(presets).isNotEmpty()
            assertThat(presets).isInStrictOrder()
        }
    }
}
