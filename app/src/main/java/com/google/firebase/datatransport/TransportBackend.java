package com.google.firebase.datatransport;

/**
 * Stand-in for the qualifier from com.google.firebase:firebase-datatransport, which app/build.gradle.kts
 * excludes to save APK size. FirebaseMessagingRegistrar loads this class to declare an optional
 * dependency; with nothing providing it, FCM skips the BigQuery delivery-metrics export (off by default).
 * Delete this file if firebase-datatransport comes back (the build then fails on a duplicate class).
 */
public @interface TransportBackend {}
