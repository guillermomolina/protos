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
 */
package com.guillermomolina.protos.execution;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.callables.ProtosNativeClosureBody;
import com.guillermomolina.protos.runtime.lookup.ProtosSlotLookupResult;
import com.guillermomolina.protos.runtime.numeric.ProtosNumericHashKey;
import com.oracle.truffle.api.dsl.GenerateNodeFactory;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.guillermomolina.protos.runtime.*;  import java.util.*;
public final class ProtosStandardIdentityMapProtocol {
 private static final class StandardAtIfAbsentBody implements ProtosNativeClosureBody {
  @Override
  public Object execute(ProtosActivation activation, List<?> arguments) {
   return atIfAbsent(activation, arguments);
  }
 }

 private static final ProtosNativeClosureBody STANDARD_AT_IF_ABSENT_BODY =
         new StandardAtIfAbsentBody();
 private static final ProtosClosureValue STANDARD_AT_IF_ABSENT =
         ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_IDENTITY_MAP_PROTOCOL_STANDARD_AT_IF_ABSENT, STANDARD_AT_IF_ABSENT_BODY);
 private static final ProtosNativeClosureBody STANDARD_EACH_BODY =
         ProtosStandardIdentityMapProtocol::each;
 private static final ProtosClosureValue STANDARD_EACH =
         ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_IDENTITY_MAP_PROTOCOL_STANDARD_EACH, STANDARD_EACH_BODY);

 private ProtosStandardIdentityMapProtocol(){}

 static boolean isStandardAtIfAbsentImplementation(ProtosClosureValue closure) {
  return closure.nativeBody().orElse(null) == STANDARD_AT_IF_ABSENT_BODY;
 }

 static boolean isStandardAtIfAbsentImplementation(
         ProtosNativeClosureBody body) {
  return body instanceof StandardAtIfAbsentBody;
 }

 static boolean isCanonicalStandardAtIfAbsentSelection(
         ProtosClosureValue behavior,
         ProtosObjectValue home,
         ProtosActivation caller) {
  return behavior == STANDARD_AT_IF_ABSENT
          && caller.prelude()
                  .map(prelude -> prelude.identityMapPrototype() == home)
                  .orElse(false);
 }

 static boolean isStandardEachImplementation(ProtosClosureValue closure) {
  return closure.nativeBody().orElse(null) == STANDARD_EACH_BODY;
 }

 static boolean isCanonicalStandardEachSelection(
         ProtosClosureValue behavior,
         ProtosObjectValue home,
         ProtosActivation caller) {
  return behavior == STANDARD_EACH
          && caller.prelude()
                  .map(prelude -> prelude.identityMapPrototype() == home)
                  .orElse(false);
 }
 public static void install(ProtosObjectValue p){
  for(String s:List.of("construct","at","atPut","containsKey","atIfAbsent","remove","size","each"))if(p.hasLocalSlot(s))throw new IllegalStateException("Core IdentityMap already defines "+s);
  p.createLocalSlot("construct",ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_IDENTITY_MAP_PROTOCOL_CONSTRUCT, (a,x)->{arity(a,x,0);if(!(a.receiver() instanceof ProtosObjectValue r)||!delegatesTo(r,p))throw err(a);return new ProtosIdentityMapValue(r);}));
  p.createLocalSlot("at",ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_IDENTITY_MAP_PROTOCOL_AT, (a,x)->{var m=map(a);arity(a,x,1);var e=find(m,x.get(0));if(e==null)throw err(a);return e.value();}));
  p.createLocalSlot("containsKey",ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_IDENTITY_MAP_PROTOCOL_CONTAINS_KEY, (a,x)->{var m=map(a);arity(a,x,1);return find(m,x.get(0))==null?Boolean.FALSE:Boolean.TRUE;}));
  p.createLocalSlot("atIfAbsent", STANDARD_AT_IF_ABSENT);
  p.createLocalSlot("atPut",ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_IDENTITY_MAP_PROTOCOL_AT_PUT, ProtosStandardIdentityMapProtocol::atPut));
  p.createLocalSlot("remove",ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_IDENTITY_MAP_PROTOCOL_REMOVE, ProtosStandardIdentityMapProtocol::remove));
  p.createLocalSlot("size",ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_IDENTITY_MAP_PROTOCOL_SIZE, (a,x)->{var m=map(a);arity(a,x,0);return ProtosNumericValueSupport.integer(m.keyedSize());}));
  p.createLocalSlot("each", STANDARD_EACH);
 }
 private static Object atPut(ProtosActivation a, List<?> x) {
  return atPut(a.receiver(), a.preludeOrNullForRuntime(), x.size(),
          x.size() == 2 ? x.get(0) : null, x.size() == 2 ? x.get(1) : null);
 }

 /*
  * The identity-keyed association shared by the activation body and the
  * kernel: the receiver map, the key and the value alone decide it, so a
  * correct ordinary execution needs no activation. A closed or malformed
  * invocation signals the standard Error from the effective Prelude, with
  * the same handler selection as every other kernel builtin.
  */
 private static Object atPut(
         Object candidate, ProtosPrelude prelude, int suppliedCount, Object key, Object value) {
  if (!(candidate instanceof ProtosIdentityMapValue m)) throw ProtosBuiltinKernelNode.error(prelude);
  if (suppliedCount != 2) throw ProtosBuiltinKernelNode.error(prelude);
  if (m.isFrozen()) throw ProtosBuiltinKernelNode.error(prelude);
  ProtosNumericHashKey h = ProtosNumericHashKey.fromIdentity(key);
  var e = find(m, key, h);
  if (e != null) { m.replaceValue(e, value); return value; }
  if (!m.isOpen()) throw ProtosBuiltinKernelNode.error(prelude);
  m.append(key, h, value);
  return value;
 }

 private static Object remove(ProtosActivation a, List<?> x) {
  return remove(a.receiver(), a.preludeOrNullForRuntime(), x.size(),
          x.size() == 1 ? x.get(0) : null);
 }

 /*
  * The identity-keyed removal shared by the activation body and the kernel:
  * the receiver map and the key alone decide it. A closed map or a missing
  * entry signals the standard Error from the effective Prelude.
  */
 private static Object remove(
         Object candidate, ProtosPrelude prelude, int suppliedCount, Object key) {
  if (!(candidate instanceof ProtosIdentityMapValue m)) throw ProtosBuiltinKernelNode.error(prelude);
  if (suppliedCount != 1) throw ProtosBuiltinKernelNode.error(prelude);
  if (!m.isOpen()) throw ProtosBuiltinKernelNode.error(prelude);
  var e = find(m, key);
  if (e == null) throw ProtosBuiltinKernelNode.error(prelude);
  return m.remove(e);
 }

 @GenerateNodeFactory
 abstract static class AtPutNode extends ProtosBuiltinKernelNode {
  @Specialization
  static Object doAtPut(VirtualFrame frame, ProtosNativeClosureBody body) {
   Object[] arguments = frame.getArguments();
   int count = argumentCount(arguments);
   return atPut(ProtosFrameArguments.currentReceiver(arguments),
           ProtosFrameArguments.preludeOrNull(arguments), count,
           count == 2 ? argument(arguments, 0) : null,
           count == 2 ? argument(arguments, 1) : null);
  }
 }

 @GenerateNodeFactory
 abstract static class RemoveNode extends ProtosBuiltinKernelNode {
  @Specialization
  static Object doRemove(VirtualFrame frame, ProtosNativeClosureBody body) {
   Object[] arguments = frame.getArguments();
   int count = argumentCount(arguments);
   return remove(ProtosFrameArguments.currentReceiver(arguments),
           ProtosFrameArguments.preludeOrNull(arguments), count,
           count == 1 ? argument(arguments, 0) : null);
  }
 }

 private static Object atIfAbsent(ProtosActivation a, List<?> x) {
  var m = map(a);
  arity(a, x, 2);
  var entry = find(m, x.get(0));
  if (entry != null) {
   return entry.value();
  }
  return ProtosInvocation.invoke(x.get(1), List.of(), a);
 }
 private static Object each(ProtosActivation a, List<?> x) {
  var m = map(a);
  arity(a, x, 1);
  Object block = x.get(0);
  requireInvokableForStructured(block, a);
  ProtosIndexedSnapshot snapshot = m.associationIndexedSnapshot();
  int length = snapshot.length();
  for (int index = 0; index < length; index++) {
   ProtosInvocation.invoke(block, List.of(snapshot.keyAt(index), snapshot.valueAt(index)), a);
  }
  return m;
 }
 static ProtosIdentityMapValue.Entry findForStructured(
         ProtosIdentityMapValue map,
         Object key) {
  return find(map, key);
 }

 private static ProtosIdentityMapValue.Entry find(ProtosIdentityMapValue m,Object k){
  return find(m,k,ProtosNumericHashKey.fromIdentity(k));
 }
 private static ProtosIdentityMapValue.Entry find(ProtosIdentityMapValue m,Object k,ProtosNumericHashKey h){
  return m.findIdentical(k,h);
 }
 private static ProtosIdentityMapValue map(ProtosActivation a){if(!(a.receiver() instanceof ProtosIdentityMapValue m))throw err(a);return m;} private static void arity(ProtosActivation a,List<?> x,int n){if(x.size()!=n)throw err(a);}
 static void requireInvokableForStructured(Object c, ProtosActivation a) {
  ProtosPrelude p = a.prelude().orElseThrow();
  ProtosSlotLookupResult selected;
  try {
   selected = ProtosValueLookup.lookup(c, "call", p).orElse(null);
   if (selected == null) {
    throw err(a);
   }
  } catch (UnsupportedOperationException unsupportedRepresentation) {
   throw err(a);
  }
  if (!(selected.value() instanceof ProtosClosureValue)) {
   throw err(a);
  }
 }
 private static boolean delegatesTo(ProtosObjectValue r,ProtosObjectValue p){Object c=r;while(c instanceof ProtosObjectValue o){if(o==p)return true;c=o.parent().orElse(null);}return false;} private static ProtosSignalException err(ProtosActivation a){return new ProtosSignalException(ProtosCoreErrors.newError(a));}
}
