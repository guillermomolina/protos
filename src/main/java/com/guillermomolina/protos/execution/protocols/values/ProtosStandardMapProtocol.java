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
public final class ProtosStandardMapProtocol {
 enum StructuredReadLookupKind { AT, CONTAINS_KEY, AT_IF_ABSENT }

 private static final ProtosNativeClosureBody STANDARD_CONSTRUCT_BODY =
         ProtosStandardMapProtocol::construct;

 private static final ProtosNativeClosureBody STANDARD_AT_BODY =
         ProtosStandardMapProtocol::at;
 private static final ProtosClosureValue STANDARD_AT =
         ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_MAP_PROTOCOL_STANDARD_AT, STANDARD_AT_BODY);
 private static final ProtosNativeClosureBody STANDARD_AT_PUT_BODY =
         ProtosStandardMapProtocol::atPut;
 private static final ProtosClosureValue STANDARD_AT_PUT =
         ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_MAP_PROTOCOL_STANDARD_AT_PUT, STANDARD_AT_PUT_BODY);
 private static final ProtosNativeClosureBody STANDARD_CONTAINS_KEY_BODY =
         ProtosStandardMapProtocol::containsKey;
 private static final ProtosClosureValue STANDARD_CONTAINS_KEY =
         ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_MAP_PROTOCOL_STANDARD_CONTAINS_KEY, STANDARD_CONTAINS_KEY_BODY);
 private static final ProtosNativeClosureBody STANDARD_AT_IF_ABSENT_BODY =
         ProtosStandardMapProtocol::atIfAbsent;
 private static final ProtosClosureValue STANDARD_AT_IF_ABSENT =
         ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_MAP_PROTOCOL_STANDARD_AT_IF_ABSENT, STANDARD_AT_IF_ABSENT_BODY);
 private static final ProtosNativeClosureBody STANDARD_REMOVE_BODY =
         ProtosStandardMapProtocol::remove;
 private static final ProtosClosureValue STANDARD_REMOVE =
         ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_MAP_PROTOCOL_STANDARD_REMOVE, STANDARD_REMOVE_BODY);
 private static final ProtosNativeClosureBody STANDARD_EACH_BODY =
         ProtosStandardMapProtocol::each;
 private static final ProtosClosureValue STANDARD_EACH =
         ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_MAP_PROTOCOL_STANDARD_EACH, STANDARD_EACH_BODY);
 private static final class StandardMatchBody implements ProtosNativeClosureBody {
  @Override
  public Object execute(ProtosActivation activation, List<?> arguments) {
   return match(activation, arguments);
  }
 }

 private static final ProtosNativeClosureBody STANDARD_MATCH_BODY =
         new StandardMatchBody();
 private static final ProtosClosureValue STANDARD_MATCH =
         ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_MAP_PROTOCOL_STANDARD_MATCH, STANDARD_MATCH_BODY);

 private ProtosStandardMapProtocol(){}

 static record StableAssociation(
         Object key,
         ProtosNumericHashKey recordedHash,
         Object value) {
  StableAssociation {
   Objects.requireNonNull(key, "key");
   Objects.requireNonNull(recordedHash, "recordedHash");
   Objects.requireNonNull(value, "value");
  }
 }

 static StableAssociation[] stableSnapshot(ProtosMapValue map) {
  Objects.requireNonNull(map, "map");
  ProtosMapValue.Entry[] entries = map.keyedEntrySnapshotForRuntime();
  StableAssociation[] snapshot = new StableAssociation[entries.length];
  for (int index = 0; index < entries.length; index++) {
   ProtosMapValue.Entry entry = entries[index];
   snapshot[index] =
           new StableAssociation(
                   entry.key(),
                   entry.recordedHash(),
                   entry.value());
  }
  return snapshot;
 }

 static ProtosNumericHashKey queryHash(
         ProtosMapValue map,
         Object queryKey,
         ProtosActivation activation) {
  return hash(map, queryKey, activation);
 }

 static int findStableAssociationIndex(
         ProtosMapValue map,
         StableAssociation[] snapshot,
         Object queryKey,
         ProtosNumericHashKey queryHash,
         ProtosActivation activation) {
  for (int index = 0; index < snapshot.length; index++) {
   StableAssociation association = snapshot[index];
   if (matchesStoredKey(
           map,
           queryKey,
           queryHash,
           association.key(),
           association.recordedHash(),
           activation)) {
    return index;
   }
  }
  return -1;
 }

 static StructuredReadLookupKind structuredReadLookupKindForImplementation(
         ProtosClosureValue closure) {
  ProtosNativeClosureBody body = closure.nativeBody().orElse(null);
  if (body == STANDARD_AT_BODY) {
   return StructuredReadLookupKind.AT;
  }
  if (body == STANDARD_CONTAINS_KEY_BODY) {
   return StructuredReadLookupKind.CONTAINS_KEY;
  }
  if (body == STANDARD_AT_IF_ABSENT_BODY) {
   return StructuredReadLookupKind.AT_IF_ABSENT;
  }
  return null;
 }

 private static boolean isCanonicalMapHome(
         ProtosObjectValue home,
         ProtosActivation caller) {
  ProtosPrelude prelude = caller.prelude().orElse(null);
  return prelude != null
          && prelude.bindings().readLocalSlot("Map").orElse(null) == home;
 }

 static StructuredReadLookupKind structuredReadLookupKindForCanonicalSelection(
         ProtosClosureValue behavior,
         ProtosObjectValue home,
         ProtosActivation caller) {
  if (!isCanonicalMapHome(home, caller)) {
   return null;
  }
  if (behavior == STANDARD_AT) {
   return StructuredReadLookupKind.AT;
  }
  if (behavior == STANDARD_CONTAINS_KEY) {
   return StructuredReadLookupKind.CONTAINS_KEY;
  }
  if (behavior == STANDARD_AT_IF_ABSENT) {
   return StructuredReadLookupKind.AT_IF_ABSENT;
  }
  return null;
 }

 static boolean isStandardAtIfAbsentImplementation(ProtosClosureValue closure) {
  return closure.nativeBody().orElse(null) == STANDARD_AT_IF_ABSENT_BODY;
 }

 static boolean isCanonicalStandardAtIfAbsentSelection(
         ProtosClosureValue behavior,
         ProtosObjectValue home,
         ProtosActivation caller) {
  return behavior == STANDARD_AT_IF_ABSENT
          && isCanonicalMapHome(home, caller);
 }

 static boolean isStandardAtPutImplementation(ProtosClosureValue closure) {
  return closure.nativeBody().orElse(null) == STANDARD_AT_PUT_BODY;
 }

 static boolean isCanonicalStandardAtPutSelection(
         ProtosClosureValue behavior,
         ProtosObjectValue home,
         ProtosActivation caller) {
  return behavior == STANDARD_AT_PUT
          && isCanonicalMapHome(home, caller);
 }

 static boolean isStandardRemoveImplementation(ProtosClosureValue closure) {
  return closure.nativeBody().orElse(null) == STANDARD_REMOVE_BODY;
 }

 static boolean isCanonicalStandardRemoveSelection(
         ProtosClosureValue behavior,
         ProtosObjectValue home,
         ProtosActivation caller) {
  return behavior == STANDARD_REMOVE
          && isCanonicalMapHome(home, caller);
 }

 static boolean isStandardEachImplementation(ProtosClosureValue closure) {
  return closure.nativeBody().orElse(null) == STANDARD_EACH_BODY;
 }

 static boolean isStandardMatchImplementation(ProtosNativeClosureBody body) {
  return body instanceof StandardMatchBody;
 }

 static boolean isCanonicalStandardMatchSelection(
         ProtosClosureValue behavior,
         ProtosObjectValue home,
         ProtosActivation caller) {
  return behavior == STANDARD_MATCH
          && isCanonicalMapHome(home, caller);
 }

 static boolean isCanonicalStandardEachSelection(
         ProtosClosureValue behavior,
         ProtosObjectValue home,
         ProtosActivation caller) {
  return behavior == STANDARD_EACH
          && isCanonicalMapHome(home, caller);
 }
 public static void install(ProtosObjectValue p){
  for(String s:List.of("construct","at","atPut","containsKey","atIfAbsent","remove","size","each","match"))if(p.hasLocalSlot(s))throw new IllegalStateException("Core Map already defines "+s);
  p.createLocalSlot("construct",ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_MAP_PROTOCOL_CONSTRUCT, STANDARD_CONSTRUCT_BODY));
  p.createLocalSlot("at", STANDARD_AT);
  p.createLocalSlot("containsKey", STANDARD_CONTAINS_KEY);
  p.createLocalSlot("atIfAbsent", STANDARD_AT_IF_ABSENT);
  p.createLocalSlot("atPut", STANDARD_AT_PUT);
  p.createLocalSlot("remove", STANDARD_REMOVE);
  p.createLocalSlot("size",ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_MAP_PROTOCOL_SIZE, (a,x)->{ProtosMapValue m=map(a);arity(a,x,0);return ProtosNumericValueSupport.integer(m.keyedSize());}));
  p.createLocalSlot("each", STANDARD_EACH);
  p.createLocalSlot("match", STANDARD_MATCH);
 }
 /**
  * D239-C1 %{...} eligibility. The factory receiver must select exactly the
  * actual standard Object.call, and must then select exactly the canonical
  * Map.construct whose home is the canonical Map factory. Both checks run
  * before any source entry is evaluated; a customized or incompatible call
  * or construct selection is rejected without fallback. The answered
  * construct selection is invoked once, with zero arguments, on the original
  * factory receiver, which is exactly what standard Object.call would send.
  */
 static ProtosSlotLookupResult selectFactoryConstructForMapConstruction(
         Object factory,
         ProtosActivation caller) {
  ProtosPrelude prelude = caller.prelude().orElseThrow();
  ProtosSlotLookupResult selectedCall;
  ProtosSlotLookupResult selectedConstruct;
  try {
   selectedCall = ProtosValueLookup.lookup(factory, "call", prelude)
           .orElseThrow(() -> err(caller));
   if (!(selectedCall.value() instanceof ProtosClosureValue call)
           || !ProtosStandardObjectProtocol.isStandardCallImplementation(call)
           || !selectedCall.home().isRootObject()) {
    throw err(caller);
   }
   selectedConstruct = ProtosValueLookup.lookup(factory, "construct", prelude)
           .orElseThrow(() -> err(caller));
  } catch (UnsupportedOperationException unsupportedRepresentation) {
   throw err(caller);
  }
  if (!(selectedConstruct.value() instanceof ProtosClosureValue behavior)
          || behavior.nativeBody().orElse(null) != STANDARD_CONSTRUCT_BODY
          || !isCanonicalMapHome(selectedConstruct.home(), caller)) {
   throw err(caller);
  }
  return selectedConstruct;
 }

 static ProtosMapValue requireMapConstructionResult(
         Object result,
         ProtosActivation caller) {
  if (!(result instanceof ProtosMapValue map)) {
   throw err(caller);
  }
  return map;
 }

 static ProtosMapValue constructForMapConstruction(
         Object factory,
         ProtosActivation caller) {
  ProtosSlotLookupResult selected =
          selectFactoryConstructForMapConstruction(factory, caller);
  ProtosClosureValue behavior =
          (ProtosClosureValue) selected.value();
  Object result =
          ProtosClosureInvoker.invokeImmediateMethod(
                  behavior,
                  factory,
                  selected.home(),
                  List.of(),
                  caller);
  return requireMapConstructionResult(result, caller);
 }

 static void defineInitialAssociationForMapConstruction(
         ProtosMapValue map,
         Object key,
         Object value,
         ProtosActivation caller) {
  if (!map.isOpen() || map.comparisonActive()) {
   throw err(caller);
  }
  ProtosNumericHashKey recordedHash = hash(map, key, caller);
  if (find(map, key, recordedHash, caller) != null) {
   throw err(caller);
  }
  if (!map.isOpen() || map.comparisonActive()) {
   throw err(caller);
  }
  map.append(key, recordedHash, value);
 }

 private static Object construct(ProtosActivation a, List<?> x) {
  return construct(a.receiver(), a.preludeOrNullForRuntime(), x.size());
 }

 /*
  * The storage construction shared by the activation body and the kernel:
  * the receiver's delegation to the observing Prelude's canonical Map
  * binding alone admits it, so a correct ordinary execution needs no
  * activation. A non-admitted receiver or arity signals the standard Error
  * from the effective Prelude.
  */
 private static Object construct(Object candidate, ProtosPrelude prelude, int suppliedCount) {
  if (suppliedCount != 0) throw ProtosBuiltinKernelNode.error(prelude);
  ProtosMapValue constructed = standardConstructionOrNull(candidate, prelude);
  if (constructed == null) {
   throw ProtosBuiltinKernelNode.error(prelude);
  }
  return constructed;
 }

 @GenerateNodeFactory
 abstract static class ConstructNode extends ProtosBuiltinKernelNode {
  @Specialization
  static Object doConstruct(VirtualFrame frame, ProtosNativeClosureBody body) {
   Object[] arguments = frame.getArguments();
   return construct(ProtosFrameArguments.currentReceiver(arguments),
           ProtosFrameArguments.preludeOrNull(arguments), argumentCount(arguments));
  }
 }

 /**
  * The validated storage construction of standard Map.construct, shared by
  * the installed native body and the direct Map literal construction: the
  * receiver must delegate to the observing Prelude's canonical Map binding,
  * and becomes the parent of the new empty Map. Answers null when the
  * receiver is not admitted; the caller then raises its ordinary Error.
  */
 static ProtosMapValue standardConstructionOrNull(
         Object receiver,
         ProtosPrelude prelude) {
  Object canonical =
          prelude == null
                  ? null
                  : prelude.bindings().readLocalSlot("Map").orElse(null);
  if (!(canonical instanceof ProtosObjectValue p)
          || !(receiver instanceof ProtosObjectValue r)
          || !delegatesTo(r, p)) {
   return null;
  }
  return newStandardMap(r);
 }

 /**
  * The storage allocation of an admitted standard construction. The caller
  * has already established the standard call and construct selections and
  * the receiver's delegation to the canonical Map binding.
  */
 static ProtosMapValue newStandardMap(ProtosObjectValue receiver) {
  return new ProtosMapValue(receiver);
 }

 /**
  * Whether {@code construct} is the installed standard Map.construct and
  * {@code home} is the observing Prelude's canonical Map binding. The
  * Prelude bindings are FROZEN, so the answer holds for the Prelude.
  */
 /** Whether {@code construct} is the standard Map construct behavior; no home is checked. */
 static boolean isStandardConstructBehavior(Object construct) {
  return construct instanceof ProtosClosureValue behavior
          && behavior.nativeBodyOrNullForRuntime() == STANDARD_CONSTRUCT_BODY;
 }

 static boolean isCanonicalStandardConstructSelection(
         Object construct,
         ProtosObjectValue home,
         ProtosPrelude prelude) {
  return prelude != null
          && isStandardConstructBehavior(construct)
          && prelude.isMapPrototypeForRuntime(home);
 }

 /**
  * The direct %{...} factory construction without an activation: the
  * complete call and construct selections of the observing Prelude, then
  * the shared storage construction. Answers null when the factory is not
  * admitted; the caller then reports the ordinary Error through
  * {@link #constructStandardForMapConstruction}.
  */
 static ProtosMapValue standardMapConstructionOrNull(
         Object factory,
         ProtosPrelude prelude) {
  if (prelude == null) {
   return null;
  }
  try {
   ProtosSlotLookupResult call =
           ProtosValueLookup.lookup(factory, "call", prelude).orElse(null);
   if (call == null
           || !(call.value() instanceof ProtosClosureValue behavior)
           || !ProtosStandardObjectProtocol.isStandardCallImplementation(behavior)
           || !call.home().isRootObject()) {
    return null;
   }
   ProtosSlotLookupResult construct =
           ProtosValueLookup.lookup(factory, "construct", prelude).orElse(null);
   if (construct == null
           || !isCanonicalStandardConstructSelection(
                   construct.value(), construct.home(), prelude)) {
    return null;
   }
  } catch (UnsupportedOperationException unsupportedRepresentation) {
   return null;
  }
  return standardConstructionOrNull(factory, prelude);
 }

 /**
  * The direct %{...} factory construction with the caller's authority: the
  * D239-C1 selections, which raise the ordinary Error for an incompatible
  * factory, followed by the shared storage construction. It never invokes
  * the selected construct through a guest call.
  */
 static ProtosMapValue constructStandardForMapConstruction(
         Object factory,
         ProtosActivation caller) {
  selectFactoryConstructForMapConstruction(factory, caller);
  ProtosMapValue constructed =
          standardConstructionOrNull(factory, caller.prelude().orElse(null));
  if (constructed == null) {
   throw err(caller);
  }
  return constructed;
 }

 private static Object at(ProtosActivation a, List<?> x) {
  ProtosMapValue m = map(a);
  arity(a, x, 1);
  ProtosMapValue.Entry entry = find(m, x.get(0), a);
  if (entry == null) {
   throw err(a);
  }
  return entry.value();
 }
 private static Object atPut(ProtosActivation a, List<?> x) {
  ProtosMapValue m = map(a);
  arity(a, x, 2);
  mutationEntry(m, a);
  Object k = x.get(0);
  Object v = x.get(1);
  ProtosNumericHashKey h = hash(m, k, a);
  ProtosMapValue.Entry e = find(m, k, h, a);
  if (e != null) {
   if (m.isFrozen()) throw err(a);
   m.replaceValue(e, v);
   return v;
  }
  if (!m.isOpen()) throw err(a);
  m.append(k, h, v);
  return v;
 }
 private static Object remove(ProtosActivation a, List<?> x) {
  ProtosMapValue m = map(a);
  arity(a, x, 1);
  mutationEntry(m, a);
  if (!m.isOpen()) throw err(a);
  ProtosMapValue.Entry e = find(m, x.get(0), a);
  if (e == null || !m.isOpen()) throw err(a);
  return m.remove(e);
 }
 private static Object containsKey(ProtosActivation a, List<?> x) {
  ProtosMapValue m = map(a);
  arity(a, x, 1);
  return find(m, x.get(0), a) == null
          ? Boolean.FALSE
          : Boolean.TRUE;
 }
 private static Object atIfAbsent(ProtosActivation a, List<?> x) {
  ProtosMapValue m = map(a);
  arity(a, x, 2);
  ProtosMapValue.Entry entry = find(m, x.get(0), a);
  if (entry != null) {
   return entry.value();
  }
  return ProtosInvocation.invoke(x.get(1), List.of(), a);
 }
 private static Object each(ProtosActivation a, List<?> x) {
  ProtosMapValue m = map(a);
  arity(a, x, 1);
  Object block = x.get(0);
  requireInvokableForStructured(block, a);
  for (var entry : m.associationSnapshot()) {
   ProtosInvocation.invoke(block, List.of(entry.getKey(), entry.getValue()), a);
  }
  return m;
 }

 private static Object match(ProtosActivation a, List<?> x) {
  ProtosMapValue matcher = map(a);
  arity(a, x, 1);

  Object subjectValue = x.get(0);
  if (!(subjectValue instanceof ProtosMapValue subject)) {
   return Boolean.FALSE;
  }

  StableAssociation[] matcherSnapshot = stableSnapshot(matcher);
  StableAssociation[] subjectSnapshot = stableSnapshot(subject);

  List<Object> childMatchers = new ArrayList<>();
  List<Object> selectedValues = new ArrayList<>();

  for (StableAssociation requirement : matcherSnapshot) {
   ProtosNumericHashKey queryHash = queryHash(subject, requirement.key(), a);
   int subjectIndex =
           findStableAssociationIndex(
                   subject,
                   subjectSnapshot,
                   requirement.key(),
                   queryHash,
                   a);
   if (subjectIndex < 0) {
    return Boolean.FALSE;
   }

   childMatchers.add(requirement.value());
   selectedValues.add(subjectSnapshot[subjectIndex].value());
  }

  ProtosCaptureArrayBuilder captures = null;

  for (int index = 0; index < childMatchers.size(); index++) {
   Object outcome =
           ProtosInvocation.invokeMessage(
                   childMatchers.get(index),
                   "match",
                   List.of(selectedValues.get(index)),
                   a);

   if (outcome == Boolean.FALSE) {
    return Boolean.FALSE;
   }

   if (outcome == Boolean.TRUE) {
    continue;
   }

   if (outcome instanceof ProtosArrayValue childCaptures) {
    ProtosIndexedSnapshot observedCaptures = childCaptures.indexedGenerationSnapshot();
    if (observedCaptures.length() == 0) {
     throw err(a);
    }
    if (captures == null) {
     captures = new ProtosCaptureArrayBuilder();
    }
    for (int captureIndex = 0; captureIndex < observedCaptures.length(); captureIndex++) {
     captures.add(observedCaptures.at(captureIndex));
    }
    continue;
   }

   throw err(a);
  }

  if (captures == null || captures.isEmpty()) {
   return Boolean.TRUE;
  }

  return ProtosArrayValue.FromArrayNode.getUncached().execute(
          a.prelude()
                  .orElseThrow(
                          () ->
                                  new IllegalStateException(
                                          "standard Map.match requires an owning Core prelude"))
                  .arrayPrototype(),
          captures.toObjectArray());
 }
 private static ProtosMapValue.Entry find(ProtosMapValue m,Object k,ProtosActivation a){
  return find(m,k,hash(m,k,a),a);
 }
 private static ProtosMapValue.Entry find(ProtosMapValue m,Object k,ProtosNumericHashKey h,ProtosActivation a){
  ProtosMapValue.Candidates candidates=m.candidatesForRecordedHash(h);
  for(int index=0;index<candidates.size();index++){
   ProtosMapValue.Entry e=candidates.get(index);
   if(matchesStoredKey(m,k,h,e.key(),e.recordedHash(),a))return e;
  }
  return null;
 }
 private static boolean matchesStoredKey(
         ProtosMapValue map,
         Object queryKey,
         ProtosNumericHashKey queryHash,
         Object storedKey,
         ProtosNumericHashKey recordedHash,
         ProtosActivation activation) {
  if(!recordedHash.equals(queryHash))return false;
  map.enterComparison();
  Object comparison;
  try{
   comparison=ProtosInvocation.invokeMessage(
           queryKey,
           "==",
           List.of(storedKey),
           activation);
  }finally{
   map.leaveComparison();
  }
  return requireEqualityResultForStructured(comparison, activation);
 }
 private static ProtosNumericHashKey hash(ProtosMapValue m,Object k,ProtosActivation a){m.enterComparison();Object h;try{h=ProtosInvocation.invokeMessage(k,"hash",List.of(),a);}finally{m.leaveComparison();}return requireHashResultForStructured(h,a);}
 static ProtosNumericHashKey requireHashResultForStructured(Object h, ProtosActivation a) {
  if (ProtosNumericValueSupport.isCurrentInteger(h)) {
   return ProtosNumericHashKey.fromSemanticInteger(h);
  }
  throw err(a);
 }
 static boolean requireEqualityResultForStructured(Object q, ProtosActivation a) {
  if (q == Boolean.TRUE) {
   return true;
  }
  if (q == Boolean.FALSE) {
   return false;
  }
  throw err(a);
 }
 private static void mutationEntry(ProtosMapValue m, ProtosActivation a) {
  requireMutationEntryForStructured(m, a);
 }
 static void requireMutationEntryForStructured(
         ProtosMapValue m, ProtosActivation a) {
  if (m.comparisonActive() || m.isFrozen()) throw err(a);
 }
 private static ProtosMapValue map(ProtosActivation a){if(!(a.receiver() instanceof ProtosMapValue m))throw err(a);return m;}
 private static void arity(ProtosActivation a,List<?> x,int n){if(x.size()!=n)throw err(a);}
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
 private static boolean delegatesTo(ProtosObjectValue r,ProtosObjectValue p){Object c=r;while(c instanceof ProtosObjectValue o){if(o==p)return true;c=o.parent().orElse(null);}return false;}
 private static ProtosSignalException err(ProtosActivation a){return new ProtosSignalException(ProtosCoreErrors.newError(a));}
}
