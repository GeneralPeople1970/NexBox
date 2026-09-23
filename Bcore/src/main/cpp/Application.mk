APP_ABI := armeabi-v7a arm64-v8a
APP_PLATFORM := android-24
APP_STL := c++_static
ifeq ($(NDK_DEBUG),1)
APP_OPTIM := debug
APP_CFLAGS += -fno-omit-frame-pointer
else
APP_OPTIM := release
endif
APP_THIN_ARCHIVE := true
APP_PIE := true
APP_SUPPORT_FLEXIBLE_PAGE_SIZES := true
