#pragma once
#include <string>
#if !defined(__ANDROID__)
// The device model for the netplay name (Linux): device tree, else DMI, else the host name.
std::string hostDeviceModel();
#endif
