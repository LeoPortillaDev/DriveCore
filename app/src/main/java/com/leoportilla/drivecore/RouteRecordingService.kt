package com.leoportilla.drivecore

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlin.math.*

data class TripSummary(val id: Long, val started: Long, val ended: Long?, val distanceKm: Double, val points: Int)

class TripStore(context: Context) : SQLiteOpenHelper(context, "drivecore_trips.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE trips(id INTEGER PRIMARY KEY AUTOINCREMENT, started INTEGER NOT NULL, ended INTEGER, distance REAL NOT NULL DEFAULT 0, last_lat REAL, last_lon REAL)")
        db.execSQL("CREATE TABLE points(id INTEGER PRIMARY KEY AUTOINCREMENT, trip_id INTEGER NOT NULL, lat REAL NOT NULL, lon REAL NOT NULL, time INTEGER NOT NULL, speed REAL, accuracy REAL, FOREIGN KEY(trip_id) REFERENCES trips(id))")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}
    @Synchronized fun startTrip(): Long {
        val values = ContentValues().apply { put("started", System.currentTimeMillis()) }
        return writableDatabase.insert("trips", null, values)
    }
    @Synchronized fun addPoint(id: Long, location: Location) {
        val db = writableDatabase
        val c = db.rawQuery("SELECT last_lat,last_lon,distance FROM trips WHERE id=?", arrayOf(id.toString()))
        var distance = 0.0
        var lastLat: Double? = null
        var lastLon: Double? = null
        if (c.moveToFirst()) {
            if (!c.isNull(0) && !c.isNull(1)) { lastLat = c.getDouble(0); lastLon = c.getDouble(1) }
            distance = c.getDouble(2)
        }
        c.close()
        if (lastLat != null && lastLon != null) {
            val result = FloatArray(1)
            Location.distanceBetween(lastLat, lastLon, location.latitude, location.longitude, result)
            if (result[0] in 2f..200f && location.accuracy <= 60f) distance += result[0] / 1000.0
        }
        val p = ContentValues().apply {
            put("trip_id", id); put("lat", location.latitude); put("lon", location.longitude)
            put("time", location.time); put("speed", location.speed); put("accuracy", location.accuracy)
        }
        db.insert("points", null, p)
        val t = ContentValues().apply { put("distance", distance); put("last_lat", location.latitude); put("last_lon", location.longitude) }
        db.update("trips", t, "id=?", arrayOf(id.toString()))
    }
    @Synchronized fun finishTrip(id: Long) {
        val v = ContentValues().apply { put("ended", System.currentTimeMillis()) }
        writableDatabase.update("trips", v, "id=?", arrayOf(id.toString()))
    }
    @Synchronized fun activeTrip(): TripSummary? {
        val c = readableDatabase.rawQuery("SELECT id,started,ended,distance,(SELECT COUNT(*) FROM points WHERE trip_id=trips.id) FROM trips WHERE ended IS NULL ORDER BY id DESC LIMIT 1", null)
        val result = if (c.moveToFirst()) TripSummary(c.getLong(0), c.getLong(1), null, c.getDouble(3), c.getInt(4)) else null
        c.close(); return result
    }
    @Synchronized fun recentTrips(): List<TripSummary> {
        val c = readableDatabase.rawQuery("SELECT id,started,ended,distance,(SELECT COUNT(*) FROM points WHERE trip_id=trips.id) FROM trips ORDER BY id DESC LIMIT 20", null)
        val list = mutableListOf<TripSummary>()
        while (c.moveToNext()) list.add(TripSummary(c.getLong(0), c.getLong(1), if (c.isNull(2)) null else c.getLong(2), c.getDouble(3), c.getInt(4)))
        c.close(); return list
    }
}

class RouteRecordingService : Service(), LocationListener {
    private lateinit var locationManager: LocationManager
    private lateinit var store: TripStore
    private var tripId: Long = -1
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onCreate() {
        super.onCreate()
        store = TripStore(this)
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopRecording(); return START_NOT_STICKY }
        createChannel()
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle("DriveCore está gravando sua rota")
            .setContentText("GPS ativo • toque em Viagens para encerrar")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true).build()
        startForeground(71, notification)
        if (tripId <= 0) tripId = store.activeTrip()?.id ?: store.startTrip()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            stopSelf(); return START_NOT_STICKY
        }
        try {
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 3000L, 5f, this, Looper.getMainLooper())
            locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 5000L, 10f, this, Looper.getMainLooper())
        } catch (_: Exception) { stopRecording() }
        return START_STICKY
    }
    override fun onLocationChanged(location: Location) {
        if (tripId > 0 && location.accuracy <= 60f) store.addPoint(tripId, location)
    }
    private fun stopRecording() {
        try { locationManager.removeUpdates(this) } catch (_: Exception) {}
        if (tripId > 0) store.finishTrip(tripId)
        tripId = -1
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL, "Gravação de rota", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }
    override fun onDestroy() { try { locationManager.removeUpdates(this) } catch (_: Exception) {}; super.onDestroy() }
    companion object {
        const val ACTION_START = "com.leoportilla.drivecore.START_ROUTE"
        const val ACTION_STOP = "com.leoportilla.drivecore.STOP_ROUTE"
        private const val CHANNEL = "drivecore_route"
    }
}
