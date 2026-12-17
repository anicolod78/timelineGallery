package it.photogallery

import it.photogallery.data.DateResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar
import java.util.GregorianCalendar

class DateResolverTest {

    private fun parts(millis: Long?): Triple<Int, Int, Int>? {
        if (millis == null) return null
        val c = GregorianCalendar()
        c.timeInMillis = millis
        return Triple(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
    }

    private fun time(millis: Long?): Triple<Int, Int, Int>? {
        if (millis == null) return null
        val c = GregorianCalendar()
        c.timeInMillis = millis
        return Triple(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), c.get(Calendar.SECOND))
    }

    @Test
    fun whatsappImage() {
        assertEquals(Triple(2023, 12, 25), parts(DateResolver.fromName("IMG-20231225-WA0001.jpg")))
    }

    @Test
    fun whatsappVideo() {
        assertEquals(Triple(2021, 1, 3), parts(DateResolver.fromName("VID-20210103-WA0007.mp4")))
    }

    @Test
    fun whatsappBusinessSticker() {
        assertEquals(Triple(2022, 6, 30), parts(DateResolver.fromName("STK-20220630-WA0000.webp")))
    }

    @Test
    fun cameraWithTime() {
        val t = DateResolver.fromName("IMG_20231225_101112.jpg")
        assertEquals(Triple(2023, 12, 25), parts(t))
        assertEquals(Triple(10, 11, 12), time(t))
    }

    @Test
    fun pixel() {
        val t = DateResolver.fromName("PXL_20240704_183045123.jpg")
        assertEquals(Triple(2024, 7, 4), parts(t))
        assertEquals(Triple(18, 30, 45), time(t))
    }

    @Test
    fun screenshot() {
        assertEquals(Triple(2020, 2, 29), parts(DateResolver.fromName("Screenshot_20200229-235959.png")))
    }

    @Test
    fun telegram() {
        val t = DateResolver.fromName("photo_2019-11-05_08-09-10.jpg")
        assertEquals(Triple(2019, 11, 5), parts(t))
        assertEquals(Triple(8, 9, 10), time(t))
    }

    @Test
    fun signal() {
        assertEquals(Triple(2022, 3, 14), parts(DateResolver.fromName("signal-2022-03-14-151617.jpeg")))
    }

    @Test
    fun isoDateOnly() {
        assertEquals(Triple(2018, 8, 1), parts(DateResolver.fromName("2018-08-01.png")))
    }

    @Test
    fun plainNameHasNoDate() {
        assertNull(DateResolver.fromName("foto vacanze.jpg"))
    }

    @Test
    fun impossibleDateIsRejected() {
        assertNull(DateResolver.fromName("IMG-20231345-WA0001.jpg"))
    }

    @Test
    fun yearTooOldIsRejected() {
        assertNull(DateResolver.fromName("IMG_19700101_000000.jpg"))
    }

    @Test
    fun randomDigitsAreNotADate() {
        assertNull(DateResolver.fromName("DSC00123.JPG"))
    }

    @Test
    fun epochMillisInName() {
        val t = DateResolver.fromName("1703502672000.jpg")
        assertEquals(Triple(2023, 12, 25), parts(t))
    }
}
