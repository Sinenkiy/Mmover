package com.divinegames.mmover.diagnostics

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.divinegames.mmover.MainThreadScheduler

internal class ReviewDiagnosticsViewModel(application: Application) : AndroidViewModel(application) {
    private val mutableState = MutableLiveData(DiagnosticState())
    val state: LiveData<DiagnosticState> = mutableState
    val controller = DiagnosticReviewController(
        NativeDiagnosticReviewClient(application), MainThreadScheduler()
    ) { state ->
        mutableState.value = state
        // Only stages and exception class names; never log SDK payloads, accounts or review text.
        Log.i("RuStoreDiagnostic", "${state.phase} ${state.operation} ${state.errorName}")
    }

    override fun onCleared() {
        controller.close()
    }
}
