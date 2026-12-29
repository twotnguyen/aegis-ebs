#pragma once
#include <Arduino.h>
#include "status_led.h"

// 3 LED rời (đỏ GPIO 4, vàng GPIO 5, xanh GPIO 6). Đèn RGB trên board vẫn do status_led lo.
//   Cảnh báo chưa xác nhận: EMERGENCY/CRITICAL đỏ nháy, WARNING/INFO vàng nháy.
//   Đã xác nhận nhưng còn hiệu lực: đèn đó sáng đứng.
//   Không có cảnh báo: xanh sáng đứng khi online, vàng nháy khi đang nối mạng, đỏ nháy khi lỗi.
//   SOS: đỏ sáng đứng khi đang giữ nút, nháy nhanh khi đã kích hoạt / đang chờ server.
void hwLedsBegin();
void hwLedsSetRaw(bool red, bool yellow, bool green);  // direct control for hardware self-test
void hwLedsConfirm();  // xanh sáng 1 giây xác nhận đã nhận thao tác nút
// holdState: 0 không giữ SOS, 1 đang giữ (chưa đủ 3 giây), 2 đã đủ 3 giây và còn đang giữ.
// sosMode: 0 không, 1 chờ server xác nhận, 2 server đã xác nhận.
// allClear: true khi thông báo hiện tại là ALL_CLEAR -> bật LED xanh lá, không bật LED vàng/đỏ.
// sensorVisualStage: 0=none, 1=Verifying 5s (yellow blink), 2=WaitingAdmin 10s (red/yellow alt), 3=Dismissed (green)
void hwLedsUpdate(NetState net, int alertRank, bool acked, int sosMode, int holdState,
                  bool allClear = false, int sensorVisualStage = 0);
