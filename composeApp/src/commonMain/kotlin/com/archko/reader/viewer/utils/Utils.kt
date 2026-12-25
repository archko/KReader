package com.archko.reader.viewer.utils

public class Utils {
    companion object {

        fun getFileSize(size: Long): String {
            val units = arrayOf("B", "KB", "MB", "GB", "TB")
            var index = 0
            var fileSize = size.toDouble()
            while (fileSize >= 1024 && index < units.size - 1) {
                fileSize /= 1024
                index++
            }
            return String.format("%.2f %s", fileSize, units[index])
        }

    }
}
