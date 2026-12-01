package com.nexbox.core.entity.am;

import android.content.BroadcastReceiver;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Parcelable;

import java.util.UUID;

import com.nexbox.core.utils.compat.BroadcastReceiverCompat;
import com.nexbox.core.utils.compat.FrameworkMemberAccess.Member;


public class PendingResultData implements Parcelable {
    public int mType;
    public boolean mOrderedHint;
    public boolean mInitialStickyHint;
    public IBinder mToken;
    public int mSendingUser;
    public int mFlags;
    public int mResultCode;
    public String mResultData;
    public Bundle mResultExtras;
    public boolean mAbortBroadcast;
    public boolean mFinished;
    public String mBToken;
    public boolean mDeliveryFailed;
    public boolean mDeliverySkipped;
    public long mUserGeneration;

    public PendingResultData() {
        mBToken = UUID.randomUUID().toString();
    }

    public PendingResultData copyForReceiver(IBinder token) {
        PendingResultData copy = new PendingResultData();
        copy.mType = 0; // Component results always call finishReceiver, including unordered.
        copy.mOrderedHint = mOrderedHint;
        copy.mInitialStickyHint = mInitialStickyHint;
        copy.mToken = token;
        copy.mSendingUser = mSendingUser;
        copy.mUserGeneration = mUserGeneration;
        copy.mFlags = mFlags;
        copy.mResultCode = mResultCode;
        copy.mResultData = mResultData;
        copy.mResultExtras = mResultExtras == null ? null : new Bundle(mResultExtras);
        return copy;
    }

    public PendingResultData(BroadcastReceiver.PendingResult pendingResult) {
        mBToken = UUID.randomUUID().toString();
        if (pendingResult == null) throw new IllegalArgumentException("Missing framework PendingResult");
        try {
            mType = Member.RESULT_TYPE.readInt(pendingResult);
            mOrderedHint = Member.RESULT_ORDERED.readBoolean(pendingResult);
            mInitialStickyHint = Member.RESULT_STICKY.readBoolean(pendingResult);
            mToken = (IBinder) Member.RESULT_TOKEN.read(pendingResult);
            mSendingUser = Member.RESULT_USER.readInt(pendingResult);
            mFlags = Member.RESULT_FLAGS.readInt(pendingResult);
            mFinished = Member.RESULT_FINISHED.readBoolean(pendingResult);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot snapshot framework PendingResult", failure);
        }
        mResultCode = pendingResult.getResultCode();
        mResultData = pendingResult.getResultData();
        mResultExtras = pendingResult.getResultExtras(false);
        mAbortBroadcast = pendingResult.getAbortBroadcast();
    }

    public BroadcastReceiver.PendingResult build() {
        return BroadcastReceiverCompat.createResult(this);
    }


    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeInt(this.mType);
        dest.writeByte(this.mOrderedHint ? (byte) 1 : (byte) 0);
        dest.writeByte(this.mInitialStickyHint ? (byte) 1 : (byte) 0);
        dest.writeStrongBinder(this.mToken);
        dest.writeInt(this.mSendingUser);
        dest.writeInt(this.mFlags);
        dest.writeInt(this.mResultCode);
        dest.writeString(this.mResultData);
        dest.writeBundle(this.mResultExtras);
        dest.writeByte(this.mAbortBroadcast ? (byte) 1 : (byte) 0);
        dest.writeByte(this.mFinished ? (byte) 1 : (byte) 0);
        dest.writeString(this.mBToken);
        dest.writeByte(this.mDeliveryFailed ? (byte) 1 : (byte) 0);
        dest.writeLong(this.mUserGeneration);
        dest.writeByte(this.mDeliverySkipped ? (byte) 1 : (byte) 0);
    }

    public void readFromParcel(Parcel source) {
        this.mType = source.readInt();
        this.mOrderedHint = source.readByte() != 0;
        this.mInitialStickyHint = source.readByte() != 0;
        this.mToken = source.readStrongBinder();
        this.mSendingUser = source.readInt();
        this.mFlags = source.readInt();
        this.mResultCode = source.readInt();
        this.mResultData = source.readString();
        this.mResultExtras = source.readBundle();
        this.mAbortBroadcast = source.readByte() != 0;
        this.mFinished = source.readByte() != 0;
        this.mBToken = source.readString();
        this.mDeliveryFailed = source.readByte() != 0;
        this.mUserGeneration = source.readLong();
        this.mDeliverySkipped = source.readByte() != 0;
    }

    protected PendingResultData(Parcel in) {
        this.mType = in.readInt();
        this.mOrderedHint = in.readByte() != 0;
        this.mInitialStickyHint = in.readByte() != 0;
        this.mToken = in.readStrongBinder();
        this.mSendingUser = in.readInt();
        this.mFlags = in.readInt();
        this.mResultCode = in.readInt();
        this.mResultData = in.readString();
        this.mResultExtras = in.readBundle();
        this.mAbortBroadcast = in.readByte() != 0;
        this.mFinished = in.readByte() != 0;
        this.mBToken = in.readString();
        this.mDeliveryFailed = in.readByte() != 0;
        this.mUserGeneration = in.readLong();
        this.mDeliverySkipped = in.readByte() != 0;
    }

    public static final Parcelable.Creator<PendingResultData> CREATOR = new Parcelable.Creator<PendingResultData>() {
        @Override
        public PendingResultData createFromParcel(Parcel source) {
            return new PendingResultData(source);
        }

        @Override
        public PendingResultData[] newArray(int size) {
            return new PendingResultData[size];
        }
    };

    @Override
    public String toString() {
        return "PendingResultData{" +
                "mType=" + mType +
                ", mOrderedHint=" + mOrderedHint +
                ", mInitialStickyHint=" + mInitialStickyHint +
                ", mSendingUser=" + mSendingUser +
                ", mFlags=" + mFlags +
                ", mResultCode=" + mResultCode +
                ", hasResultData=" + (mResultData != null) +
                ", hasResultExtras=" + (mResultExtras != null) +
                ", mAbortBroadcast=" + mAbortBroadcast +
                ", mFinished=" + mFinished +
                '}';
    }
}
