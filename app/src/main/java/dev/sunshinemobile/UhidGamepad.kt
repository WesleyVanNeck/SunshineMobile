package dev.sunshinemobile

import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/*
 * A virtual gamepad made through /dev/uhid (needs root). It uses the ids of a wired Xbox 360
 * controller, for which every Android version ships a key layout. Closing the file unplugs it.
 */
class UhidGamepad(index: Int) {
    private val dev = FileOutputStream("/dev/uhid")

    init {
        // struct uhid_event { u32 type; struct uhid_create2_req }
        val b = buffer(4 + 128 + 64 + 64 + 2 + 2 + 16 + DESCRIPTOR.size)
        b.putInt(UHID_CREATE2)
        b.put("Microsoft X-Box 360 pad ${index + 1}".toByteArray())
        b.position(4 + 128)
        b.put("sunshine-mobile/$index".toByteArray())
        b.position(4 + 128 + 64 + 64)
        b.putShort(DESCRIPTOR.size.toShort()).putShort(BUS_USB)
        b.putInt(0x045E).putInt(0x028E).putInt(0x0110).putInt(0)
        b.put(DESCRIPTOR)
        try { dev.write(b.array()) } catch (e: Exception) { dev.close(); throw e }
    }

    /* Moonlight's state: button flags, triggers 0..255, sticks -32768..32767 with up = positive. */
    fun update(buttons: Int, lt: Int, rt: Int, lx: Int, ly: Int, rx: Int, ry: Int) {
        val b = buffer(4 + 2 + REPORT_SIZE)
        b.putInt(UHID_INPUT2).putShort(REPORT_SIZE.toShort())
        b.putShort((lx + 32768).toShort()).putShort((32767 - ly).toShort())
        b.putShort((rx + 32768).toShort()).putShort((32767 - ry).toShort())
        b.put(lt.toByte()).put(rt.toByte())
        var bits = 0
        for ((flag, bit) in BUTTONS) if (buttons and flag != 0) bits = bits or (1 shl bit)
        b.putShort(bits.toShort())
        b.put(HAT[buttons and 0xF].toByte())
        dev.write(b.array())
    }

    fun close() = dev.close()

    private fun buffer(size: Int) = ByteBuffer.allocate(size).order(ByteOrder.nativeOrder())

    private companion object {
        const val UHID_CREATE2 = 11
        const val UHID_INPUT2 = 12
        const val BUS_USB: Short = 3
        const val REPORT_SIZE = 13

        // Moonlight flag -> HID button; the kernel maps button n to BTN_GAMEPAD + n.
        val BUTTONS = arrayOf(
            0x1000 to 0, 0x2000 to 1, 0x4000 to 3, 0x8000 to 4,    // A B X Y
            0x0100 to 6, 0x0200 to 7,                              // LB RB
            0x0020 to 10, 0x0010 to 11, 0x0400 to 12,              // Back Start Guide
            0x0040 to 13, 0x0080 to 14                             // stick clicks
        )
        // Index: up 1, down 2, left 4, right 8. Value: 1 = up, then clockwise; 0 = released.
        val HAT = intArrayOf(0, 1, 5, 0, 7, 8, 6, 7, 3, 2, 4, 3, 0, 1, 5, 0)

        val DESCRIPTOR = intArrayOf(
            0x05, 0x01, 0x09, 0x05, 0xA1, 0x01,                    // Generic Desktop, Gamepad
            0xA1, 0x00, 0x09, 0x30, 0x09, 0x31, 0x09, 0x33, 0x09, 0x34, // sticks: X Y Rx Ry
            0x15, 0x00, 0x27, 0xFF, 0xFF, 0x00, 0x00, 0x75, 0x10, 0x95, 0x04, 0x81, 0x02,
            0x09, 0x32, 0x09, 0x35,                                // triggers: Z Rz
            0x15, 0x00, 0x26, 0xFF, 0x00, 0x75, 0x08, 0x95, 0x02, 0x81, 0x02, 0xC0,
            0x05, 0x09, 0x19, 0x01, 0x29, 0x10,                    // 16 buttons
            0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x10, 0x81, 0x02,
            0x05, 0x01, 0x09, 0x39,                                // d-pad as hat switch
            0x15, 0x01, 0x25, 0x08, 0x75, 0x04, 0x95, 0x01, 0x81, 0x42,
            0x75, 0x04, 0x95, 0x01, 0x81, 0x03, 0xC0
        ).map { it.toByte() }.toByteArray()
    }
}
