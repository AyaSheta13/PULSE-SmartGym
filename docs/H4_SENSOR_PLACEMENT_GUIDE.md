# H4 Sensor Placement & Coordinate Transformation Guide

## 1. Reference IMU Frame
- `+X`: Along primary limb axis (toward wrist on forearm, knee on thigh)
- `+Y`: Lateral / medial axis orthogonal to limb plane
- `+Z`: Normal axis outward from IMU PCB surface

## 2. Supported `MountingOrientation` Variants
- `IDENTITY`: Standard (`+X, +Y, +Z`)
- `FLIPPED_180_Z`: Pod inverted 180° around Z (`-X, -Y, +Z`)
- `FLIPPED_180_X`: Pod flipped face-down (`+X, -Y, -Z`)
- `ROTATED_90_Z_CW`: Rotated 90° CW around Z (`+Y, -X, +Z`)
- `ROTATED_90_Z_CCW`: Rotated 90° CCW around Z (`-Y, +X, +Z`)

Both accelerometer and gyroscope vectors are transformed consistently after sensor-frame bias/offset removal. A single stationary pose cannot resolve arbitrary yaw; users must follow the explicit mounting instructions and select the mounted orientation.
