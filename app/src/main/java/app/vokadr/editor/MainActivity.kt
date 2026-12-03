package app.vokadr.editor

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import app.vokadr.editor.ui.EditorScreen
import app.vokadr.editor.ui.theme.VokadrTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            VokadrTheme {
                EditorScreen(viewModel())
            }
        }
    }
}
