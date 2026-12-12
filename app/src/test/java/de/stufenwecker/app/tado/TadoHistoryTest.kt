package de.stufenwecker.app.tado

import org.junit.Assert.assertEquals
import org.junit.Test

class TadoHistoryTest {
    private val report = """
        {"zoneType":"HEATING","measuredData":{
          "insideTemperature":{"timeSeriesType":"dataPoints","valueType":"temperature","dataPoints":[
            {"timestamp":"2026-12-11T23:00:00.000Z","value":{"celsius":20.5,"fahrenheit":68.9}},
            {"timestamp":"2026-12-11T23:15:00.000Z","value":{"celsius":20.25,"fahrenheit":68.45}}]},
          "humidity":{"timeSeriesType":"dataPoints","valueType":"percentage","percentageUnit":"UNIT_INTERVAL","dataPoints":[
            {"timestamp":"2026-12-11T23:00:00.000Z","value":0.552}]}}}
    """.trimIndent()

    @Test fun parsesTemperatureAndHumidity() {
        val h = History.parseDayReport(report)
        assertEquals(listOf(20.5, 20.25), h.temp.map { it.v })
        assertEquals(55.2, h.humidity.single().v, 0.001)
        assertEquals(1797030000000L, h.temp.first().t)
    }

    @Test fun encodeRoundTrip() {
        val h = History.parseDayReport(report)
        assertEquals(h, History.decode(h.encode()))
        assertEquals(History.EMPTY, History.decode(""))
    }

    @Test fun missingDataIsEmpty() {
        assertEquals(History.EMPTY, History.parseDayReport("{}"))
    }
}
