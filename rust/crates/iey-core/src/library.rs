pub const DEVICE_BASE: u64 = 1 << 62;
pub fn is_device(id: u64) -> bool {
    (DEVICE_BASE..DEVICE_BASE * 2).contains(&id)
}
