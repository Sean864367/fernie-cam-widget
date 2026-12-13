package ca.seansarrasin.ferniecam

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import java.util.UUID

/** Add a camera: a display name + a URL (snapshot image URL or webpage). */
class AddStreamActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_add_stream)
        val nameField = findViewById<EditText>(R.id.add_name)
        val urlField = findViewById<EditText>(R.id.add_url)
        findViewById<Button>(R.id.add_save).setOnClickListener {
            val name = nameField.text.toString().trim()
            val url = urlField.text.toString().trim()
            when {
                name.isEmpty() ->
                    Toast.makeText(this, "Give the camera a name first", Toast.LENGTH_SHORT).show()
                !Streams.isHttpUrl(url) ->
                    Toast.makeText(this, "URL must start with http:// or https://", Toast.LENGTH_SHORT).show()
                else -> {
                    val stream = CamStream(
                        id = "local-" + UUID.randomUUID().toString().take(8),
                        name = name,
                        pageUrl = url,
                        imageUrl = url,
                        metaUrl = null,
                        removable = true,
                    )
                    val existing = StreamPrefs.localStreams(this)
                    StreamPrefs.saveLocalStreams(this, existing + stream)
                    StreamPrefs.setActiveId(this, stream.id)
                    Toast.makeText(this, "Added — widget & wallpaper now showing: $name", Toast.LENGTH_SHORT).show()
                    finish()
                }
            }
        }
    }
}
