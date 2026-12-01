



#ifndef NEXBOX_BINDERHOOK_H
#define NEXBOX_BINDERHOOK_H


#include "BaseHook.h"

class BinderHook : public BaseHook{
public:
    static void init(JNIEnv *env);
    static void configureIdentity(JNIEnv *env, jclass, jint hostUid, jint guestUid);
    static jlong realCallingIdentity(JNIEnv *, jclass);
    static jlong replaceIncomingIdentity(JNIEnv *, jclass, jlong identity);
    static void setAsyncUid(JNIEnv *, jclass, jint uid);
    static void setSystemProvider(JNIEnv *, jclass, jboolean system);
};

#endif 
