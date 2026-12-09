package com.mjnaz.fi.ae.update_application

import android.app.Activity
import android.app.Activity.RESULT_CANCELED
import android.app.Activity.RESULT_OK
import android.app.Application
import android.os.Bundle
import android.util.Log
import com.google.android.play.core.appupdate.*
import com.google.android.play.core.install.InstallStateUpdatedListener
import com.google.android.play.core.install.model.*
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.embedding.engine.plugins.activity.ActivityAware
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel

class UpdateApplicationPlugin : FlutterPlugin,
    MethodChannel.MethodCallHandler,
    Application.ActivityLifecycleCallbacks,
    ActivityAware,
    EventChannel.StreamHandler {

    companion object {
        private const val TAG = "UpdateApplicationPlugin"
    }

    private lateinit var methodChannel: MethodChannel
    private lateinit var eventChannel: EventChannel
    private var installStateSink: EventChannel.EventSink? = null

    private var appUpdateManager: AppUpdateManager? = null
    private var appUpdateInfo: AppUpdateInfo? = null
    private var appUpdateType: Int? = null
    private var updateResult: MethodChannel.Result? = null

    private var activity: Activity? = null

    // Streams every install state to Dart (installUpdateListener) and finishes a pending flexible update.
    private val installStateUpdatedListener = InstallStateUpdatedListener { state ->
        emitInstallState(state.installStatus())
        if (appUpdateType != AppUpdateType.FLEXIBLE) return@InstallStateUpdatedListener
        when {
            state.installStatus() == InstallStatus.DOWNLOADED -> finishUpdate { it.success(null) }
            state.installErrorCode() != InstallErrorCode.NO_ERROR ->
                finishUpdate { it.error("INSTALL_ERROR", state.installErrorCode().toString(), null) }
        }
    }

    // --- Stream Handler ---
    override fun onListen(arguments: Any?, events: EventChannel.EventSink?) {
        installStateSink = events
    }

    override fun onCancel(arguments: Any?) {
        installStateSink = null
    }

    private fun emitInstallState(status: Int) {
        installStateSink?.success(status)
    }

    // --- Plugin Lifecycle ---
    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        methodChannel = MethodChannel(binding.binaryMessenger, "update_application/methods")
        eventChannel = EventChannel(binding.binaryMessenger, "update_application/stateEvents")

        methodChannel.setMethodCallHandler(this)
        eventChannel.setStreamHandler(this)

        appUpdateManager = AppUpdateManagerFactory.create(binding.applicationContext)
        appUpdateManager?.registerListener(installStateUpdatedListener)
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        methodChannel.setMethodCallHandler(null)
        eventChannel.setStreamHandler(null)
        appUpdateManager?.unregisterListener(installStateUpdatedListener)
        appUpdateManager = null
    }

    // --- Method Call Handler ---
    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "checkForUpdate" -> checkForUpdate(result)
            "performImmediateUpdate" -> performImmediateUpdate(result)
            "startFlexibleUpdate" -> startFlexibleUpdate(result)
            "completeFlexibleUpdate" -> completeFlexibleUpdate(result)
            else -> result.notImplemented()
        }
    }

    // --- Flutter Activity Lifecycle ---
    // Lifecycle callbacks are registered once per activity (not on every checkForUpdate) and removed on detach.
    override fun onAttachedToActivity(binding: ActivityPluginBinding) {
        activity = binding.activity
        binding.activity.application.registerActivityLifecycleCallbacks(this)
    }

    override fun onDetachedFromActivityForConfigChanges() = detachActivity()

    override fun onReattachedToActivityForConfigChanges(binding: ActivityPluginBinding) = onAttachedToActivity(binding)

    override fun onDetachedFromActivity() = detachActivity()

    private fun detachActivity() {
        activity?.application?.unregisterActivityLifecycleCallbacks(this)
        activity = null
    }

    // --- Android App Lifecycle ---
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
    override fun onActivityStarted(activity: Activity) {}

    // An immediate update the user left (e.g. app sent to background) must be resumed, as Google Play requires.
    override fun onActivityResumed(activity: Activity) {
        if (activity != this.activity || appUpdateType != AppUpdateType.IMMEDIATE) return
        appUpdateManager?.appUpdateInfo?.addOnSuccessListener { info ->
            if (info.updateAvailability() == UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS) {
                appUpdateInfo = info
                startUpdateFlow(AppUpdateType.IMMEDIATE)
            }
        }
    }

    override fun onActivityPaused(activity: Activity) {}
    override fun onActivityStopped(activity: Activity) {}
    override fun onActivityDestroyed(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

    // --- Update Logic ---
    private fun checkForUpdate(result: MethodChannel.Result) {
        if (activity == null) {
            result.error("REQUIRE_FOREGROUND_ACTIVITY", "Plugin requires a foreground activity", null)
            return
        }

        appUpdateManager?.appUpdateInfo?.addOnSuccessListener { info ->
            appUpdateInfo = info
            result.success(
                mapOf(
                    "updateAvailability" to info.updateAvailability(),
                    "immediateAllowed" to info.isUpdateTypeAllowed(AppUpdateType.IMMEDIATE),
                    "immediateAllowedPreconditions" to info.getFailedUpdatePreconditions(AppUpdateOptions.defaultOptions(AppUpdateType.IMMEDIATE)).map { it.toInt() },
                    "flexibleAllowed" to info.isUpdateTypeAllowed(AppUpdateType.FLEXIBLE),
                    "flexibleAllowedPreconditions" to info.getFailedUpdatePreconditions(AppUpdateOptions.defaultOptions(AppUpdateType.FLEXIBLE)).map { it.toInt() },
                    "availableVersionCode" to info.availableVersionCode(),
                    "installStatus" to info.installStatus(),
                    "packageName" to info.packageName(),
                    "clientVersionStalenessDays" to info.clientVersionStalenessDays(),
                    "updatePriority" to info.updatePriority()
                )
            )
        }?.addOnFailureListener {
            result.error("TASK_FAILURE", it.message, null)
        }
    }

    private fun performImmediateUpdate(result: MethodChannel.Result) {
        checkAppState(result) {
            appUpdateType = AppUpdateType.IMMEDIATE
            updateResult = result
            startUpdateFlow(AppUpdateType.IMMEDIATE)
        }
    }

    // Completes when the update is downloaded (installStateUpdatedListener); the user then calls completeFlexibleUpdate.
    private fun startFlexibleUpdate(result: MethodChannel.Result) {
        checkAppState(result) {
            appUpdateType = AppUpdateType.FLEXIBLE
            updateResult = result
            startUpdateFlow(AppUpdateType.FLEXIBLE)
        }
    }

    private fun completeFlexibleUpdate(result: MethodChannel.Result) {
        checkAppState(result) {
            appUpdateManager?.completeUpdate()
            result.success(null)
        }
    }

    // --- Utilities ---
    private fun checkAppState(result: MethodChannel.Result, action: () -> Unit) {
        when {
            appUpdateInfo == null -> result.error("REQUIRE_CHECK_FOR_UPDATE", "Call checkForUpdate first!", null)
            appUpdateManager == null -> result.error("REQUIRE_CHECK_FOR_UPDATE", "AppUpdateManager not initialized", null)
            activity == null -> result.error("REQUIRE_FOREGROUND_ACTIVITY", "Requires a foreground activity", null)
            else -> action()
        }
    }

    // startUpdateFlow reports the user's choice through its Task (there is no onActivityResult with this API).
    private fun startUpdateFlow(updateType: Int) {
        val info = appUpdateInfo
        val currentActivity = activity
        val manager = appUpdateManager
        if (info == null || currentActivity == null || manager == null) {
            finishUpdate { it.error("UPDATE_FLOW_FAILED", "Missing update info or activity", null) }
            return
        }
        manager.startUpdateFlow(info, currentActivity, AppUpdateOptions.defaultOptions(updateType))
            .addOnSuccessListener { resultCode -> handleFlowResult(updateType, resultCode) }
            .addOnFailureListener { e ->
                Log.e(TAG, "Failed to start update flow", e)
                finishUpdate { it.error("UPDATE_FLOW_FAILED", e.message, null) }
            }
    }

    private fun handleFlowResult(updateType: Int, resultCode: Int) {
        when (resultCode) {
            // Immediate: the update is done. Flexible: the download started; the result completes on DOWNLOADED.
            RESULT_OK -> if (updateType == AppUpdateType.IMMEDIATE) finishUpdate { it.success(null) }
            RESULT_CANCELED -> finishUpdate { it.error("USER_DENIED_UPDATE", resultCode.toString(), null) }
            ActivityResult.RESULT_IN_APP_UPDATE_FAILED ->
                finishUpdate { it.error("IN_APP_UPDATE_FAILED", "Update failed", null) }
        }
    }

    // Answers the pending Dart call once.
    private fun finishUpdate(answer: (MethodChannel.Result) -> Unit) {
        val result = updateResult ?: return
        updateResult = null
        answer(result)
    }
}
