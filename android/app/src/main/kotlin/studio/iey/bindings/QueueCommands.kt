package studio.iey.bindings

import com.sun.jna.Native

/** The scalar ABI borrows the same Rust queue as PlaybackQueue. */
internal object QueueCommands {
    init {
        Native.register(QueueCommands::class.java, System.getProperty("uniffi.component.iey_ffi.libraryOverride", "iey_ffi"))
    }
    external fun iey_queue_move(handle: Long, from: Int, to: Int): Long
}
