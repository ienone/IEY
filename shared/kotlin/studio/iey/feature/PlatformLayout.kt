package studio.iey.feature

// Lists of compact tracks, variable-height replies and artwork-heavy shelves have different
// costs per viewport. Keep the policy on the layout, even when navigation restores its state.
internal enum class ListContent { Tracks, Comments, Shelves }
