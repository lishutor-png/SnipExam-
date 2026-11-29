package com.example

import android.app.Application
import com.example.di.AppContainer
import com.example.di.DefaultAppContainer

class ExamGuardApp : Application() {
    val container: AppContainer by lazy {
        DefaultAppContainer(this)
    }
}
