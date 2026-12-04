/*
 * Portions adapted from the Android Open Source Project BluetoothChat sample.
 * Copyright (C) 2009 The Android Open Source Project
 * Licensed under the Apache License, Version 2.0; see LICENSE-APACHE-2.0.
 * Modernized and adapted for Index Paint.
 */
package fi.iki.ede.IndexPaint.libraries

import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.view.View
import android.view.Window
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ListView
import android.widget.TextView
import fi.iki.ede.IndexPaint.PaintApp
import fi.iki.ede.IndexPaint.R

/** Finds only devices advertising the IndexPaint service; RFCOMM still carries the drawing session. */
class DeviceListActivity : Activity() {
    private data class Peer(val device: BluetoothDevice, var rssi: Int)

    private val adapter: BluetoothAdapter? get() = BluetoothAdapter.getDefaultAdapter()
    private val peers = linkedMapOf<String, Peer>()
    private val peerAddresses = mutableListOf<String>()
    private lateinit var peersAdapter: ArrayAdapter<String>
    private lateinit var pickerTitle: TextView
    private lateinit var scanButton: Button
    private val mainHandler = Handler(Looper.getMainLooper())
    private var scannerStarted = false

    private val scanTimeout = Runnable { finishScan() }
    private val connectionMonitor = object : Runnable {
        override fun run() {
            if ((application as? PaintApp)?.isConnectedToPeer() == true) {
                setResult(RESULT_CANCELED)
                finish()
            } else {
                mainHandler.postDelayed(this, CONNECTION_MONITOR_INTERVAL_MS)
            }
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            addPeer(result.device, result.rssi)
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            results.forEach { addPeer(it.device, it.rssi) }
        }

        override fun onScanFailed(errorCode: Int) {
            scannerStarted = false
            mainHandler.removeCallbacks(scanTimeout)
            pickerTitle.setText(R.string.scan_unavailable)
            scanButton.isEnabled = true
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_INDETERMINATE_PROGRESS)
        setContentView(R.layout.device_list)
        window.setLayout(
            (resources.displayMetrics.widthPixels * 0.9f).toInt(),
            (resources.displayMetrics.heightPixels * 0.72f).toInt(),
        )
        setResult(RESULT_CANCELED)
        pickerTitle = findViewById(R.id.picker_title)
        peersAdapter = ArrayAdapter(this, R.layout.device_name)
        findViewById<ListView>(R.id.new_devices).apply {
            adapter = peersAdapter
            onItemClickListener = deviceClickListener
        }
        findViewById<View>(R.id.title_new_devices).visibility = View.VISIBLE
        scanButton = findViewById(R.id.button_scan)
        scanButton.setOnClickListener { startDiscovery() }
        findViewById<View>(R.id.connection_help).setOnClickListener { startDiscovery() }
        startDiscovery()
    }

    override fun onResume() {
        super.onResume()
        mainHandler.post(connectionMonitor)
    }

    override fun onPause() {
        mainHandler.removeCallbacks(connectionMonitor)
        super.onPause()
    }

    private val deviceClickListener = AdapterView.OnItemClickListener { parent, _, position, _ ->
        val address = peerAddresses.getOrNull(position) ?: return@OnItemClickListener
        stopScan()
        val device = peers[address]?.device ?: return@OnItemClickListener
        setResult(RESULT_OK, Intent().putExtra(EXTRA_DEVICE_ADDRESS, device.address))
        finish()
    }

    private fun addPeer(device: BluetoothDevice, rssi: Int) {
        val peer = peers[device.address]
        if (peer == null) peers[device.address] = Peer(device, rssi) else peer.rssi = rssi

        // Strongest signal first so the physically closest IndexPaint device is easiest to select.
        val sorted = peers.values.sortedByDescending { it.rssi }
        peerAddresses.clear()
        peerAddresses.addAll(sorted.map { it.device.address })
        peersAdapter.clear()
        sorted.forEach { peer ->
            val name = try { peer.device.name } catch (_: SecurityException) { null }?.takeIf { it.isNotBlank() }
                ?: getString(R.string.unnamed_indexpaint_device)
            peersAdapter.add(name)
        }
        findViewById<View>(R.id.title_new_devices).visibility = View.VISIBLE
    }

    private fun startDiscovery() {
        stopScan()
        peers.clear()
        peerAddresses.clear()
        peersAdapter.clear()
        pickerTitle.setText(R.string.scanning)
        findViewById<View>(R.id.title_new_devices).visibility = View.VISIBLE
        findViewById<View>(R.id.new_devices).visibility = View.VISIBLE
        scanButton.isEnabled = false
        setProgressBarIndeterminateVisibility(true)

        val scanner = adapter?.bluetoothLeScanner
        if (scanner == null) {
            pickerTitle.setText(R.string.scan_unavailable)
            scanButton.isEnabled = true
            setProgressBarIndeterminateVisibility(false)
            return
        }

        try {
            val filter = ScanFilter.Builder()
                .setServiceUuid(ParcelUuid(BluetoothTransport.SERVICE_UUID))
                .build()
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build()
            scanner.startScan(listOf(filter), settings, scanCallback)
            scannerStarted = true
            mainHandler.postDelayed(scanTimeout, SCAN_DURATION_MS)
        } catch (_: SecurityException) {
            pickerTitle.setText(R.string.scan_unavailable)
            scanButton.isEnabled = true
            setProgressBarIndeterminateVisibility(false)
        }
    }

    private fun finishScan() {
        stopScan()
        setProgressBarIndeterminateVisibility(false)
        pickerTitle.setText(R.string.select_device)
        if (peers.isEmpty()) peersAdapter.add(getString(R.string.none_found))
        scanButton.isEnabled = true
    }

    private fun stopScan() {
        mainHandler.removeCallbacks(scanTimeout)
        if (!scannerStarted) return
        try {
            adapter?.bluetoothLeScanner?.stopScan(scanCallback)
        } catch (_: SecurityException) {
            // The permission may have been revoked while the picker was open.
        } finally {
            scannerStarted = false
        }
    }

    override fun onDestroy() {
        stopScan()
        mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    companion object {
        const val EXTRA_DEVICE_ADDRESS = "device_address"
        private const val SCAN_DURATION_MS = 12_000L
        private const val CONNECTION_MONITOR_INTERVAL_MS = 200L
    }
}
