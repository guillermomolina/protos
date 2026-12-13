/*
 * THE LICENSED WORK IS PROVIDED UNDER THE TERMS OF THE ADAPTIVE PUBLIC LICENSE
 * ("LICENSE") AS FIRST COMPLETED BY: Guillermo Adrián Molina. ANY USE, PUBLIC
 * DISPLAY, PUBLIC PERFORMANCE, REPRODUCTION OR DISTRIBUTION OF, OR PREPARATION OF
 * DERIVATIVE WORKS BASED ON, THE LICENSED WORK CONSTITUTES RECIPIENT'S ACCEPTANCE
 * OF THIS LICENSE AND ITS TERMS, WHETHER OR NOT SUCH RECIPIENT READS THE TERMS OF
 * THE LICENSE. "LICENSED WORK" AND "RECIPIENT" ARE DEFINED IN THE LICENSE. A COPY
 * OF THE LICENSE IS LOCATED IN THE TEXT FILE ENTITLED "LICENSE.TXT" ACCOMPANYING
 * THE CONTENTS OF THIS FILE. IF A COPY OF THE LICENSE DOES NOT ACCOMPANY THIS
 * FILE, A COPY OF THE LICENSE MAY ALSO BE OBTAINED AT THE FOLLOWING WEB SITE:
 * https://github.com/guillermomolina/protos
 *
 * Software distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
 * the specific language governing rights and limitations under the License.
 *
 * Portions of this file are adapted from software with the following notice:
 *
 * Copyright (c) 2020, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * The Universal Permissive License (UPL), Version 1.0
 * https://oss.oracle.com/licenses/upl/
 */

package com.guillermomolina.protos.execution;

import com.oracle.truffle.api.CompilerDirectives;
import java.util.Arrays;

/**
 * Accumulates the captures of one structural match invocation into a growable
 * Object array and materializes them as an exact-length array. An instance
 * belongs to a single invocation and is never shared or retained beyond it.
 */
final class ProtosCaptureArrayBuilder {

    private Object[] data = new Object[8];
    private int size;

    void add(Object value) {
        if (size == data.length) {
            int capacity;
            try {
                capacity = Math.multiplyExact(size, 2);
            } catch (ArithmeticException overflow) {
                CompilerDirectives.transferToInterpreterAndInvalidate();
                throw new OutOfMemoryError();
            }
            data = copyOf(data, capacity);
        }
        data[size++] = value;
    }

    boolean isEmpty() {
        return size == 0;
    }

    Object[] toObjectArray() {
        return copyOf(data, size);
    }

    private static Object[] copyOf(Object[] source, int length) {
        try {
            return Arrays.copyOf(source, length);
        } catch (Throwable failure) {
            CompilerDirectives.transferToInterpreterAndInvalidate();
            throw failure;
        }
    }
}
