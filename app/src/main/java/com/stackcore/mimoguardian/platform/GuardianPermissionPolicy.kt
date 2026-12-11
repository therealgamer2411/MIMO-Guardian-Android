package com.stackcore.mimoguardian.platform

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/** Runtime permission lists kept separate for peer discovery and precise SOS location. */
object GuardianPermissionPolicy {
    fun meshPermissions(): Array<String> = buildList {
        when {
            Build.VERSION.SDK_INT >= 33 -> {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_ADVERTISE)
                add(Manifest.permission.BLUETOOTH_CONNECT)
                add(Manifest.permission.NEARBY_WIFI_DEVICES)
            }
            Build.VERSION.SDK_INT >= 31 -> {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_ADVERTISE)
                add(Manifest.permission.BLUETOOTH_CONNECT)
                add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            else -> {
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
                add(Manifest.permission.BLUETOOTH)
                add(Manifest.permission.BLUETOOTH_ADMIN)
            }
        }
    }.toTypedArray()

    fun relayPermissions(): Array<String> = buildList {
        addAll(meshPermissions())
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.distinct().toTypedArray()

    fun locationPermissions(): Array<String> = if (Build.VERSION.SDK_INT >= 29) {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    } else {
        arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
    }

    fun missing(context: Context, permissions: Array<String>): List<String> =
        permissions.filter {
            context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }

    fun hasAll(context: Context, permissions: Array<String>): Boolean =
        missing(context, permissions).isEmpty()
}
