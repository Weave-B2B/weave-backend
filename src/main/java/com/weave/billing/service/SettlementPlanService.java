package com.weave.billing.service;
import com.weave.billing.dto.SettlementDtos.*;
import com.weave.billing.entity.SettlementPlan;
import com.weave.billing.repository.SettlementPlanRepository;
import com.weave.project.facade.ProjectFacade;
import com.weave.common.facade.CommonFacade;
import com.weave.agreement.facade.AgreementFacade;
import com.weave.global.util.JsonFingerprint;
import com.weave.global.exception.*;
import com.weave.global.util.BusinessTime;
import java.math.BigDecimal;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
@Service @RequiredArgsConstructor @Transactional(readOnly=true)
public class SettlementPlanService {
 private final SettlementPlanRepository plans;
 private final ProjectFacade projects;
 private final CommonFacade access;
 private final AgreementFacade agreements;
 private final BillingService billing;
 private final com.weave.changerequest.facade.ChangeRequestFacade requests;
 private final com.weave.estimate.facade.EstimateFacade estimates;
 public record FinancialChange(UUID requestId,UUID agreementId,BigDecimal agreedAmount,BigDecimal estimatedCost,String currency,String decision) {}
 public java.util.List<FinancialChange> financialChanges(UUID projectId,UUID actor) {
   access.assertProjectAccess(actor,projectId);
   var grouped = new LinkedHashMap<String,java.util.List<AgreementFacade.FinalizedBudgetItem>>();
   for(var item:agreements.finalizedBudgetItems(projectId)) {
     var context=requests.getRequestItemContext(item.requestItemId());
     if(!projectId.equals(context.projectId()))throw invalid("다른 프로젝트의 합의 항목입니다.");
     grouped.computeIfAbsent(context.changeRequestId()+":"+item.agreementId(), key->new ArrayList<>()).add(item);
   }
   var output=new ArrayList<FinancialChange>();
   for(var items:grouped.values()) {
     var first=items.getFirst();var context=requests.getRequestItemContext(first.requestItemId());
     var summary=estimates.getEstimateSummary(context.reviewVersionId(),actor);
     var agreedItemIds=new HashSet<>(items.stream().map(AgreementFacade.FinalizedBudgetItem::requestItemId).toList());
     boolean partialShared=summary.lines().stream().anyMatch(line -> line.itemIds().stream().anyMatch(agreedItemIds::contains) && !agreedItemIds.containsAll(line.itemIds()));
     var selected=summary.lines().stream().filter(line -> agreedItemIds.containsAll(line.itemIds())).toList();
     var cost=selected.isEmpty()||partialShared?null:selected.stream().map(line->line.internalAmount()).reduce(BigDecimal.ZERO,BigDecimal::add);
     output.add(new FinancialChange(context.changeRequestId(),first.agreementId(),items.stream().map(AgreementFacade.FinalizedBudgetItem::amount).reduce(BigDecimal.ZERO,BigDecimal::add),cost,first.currency(),first.decision()));
   }
   return output;
 }
 private record Context(String hash,String currency,BigDecimal target,BigDecimal confirmedChangeAmount) {}
 private Context context(UUID projectId) {
   var project=projects.financialContext(projectId);var finalized=agreements.listFinalizedAmounts(projectId).stream().sorted(Comparator.comparing(AgreementFacade.FinalizedAgreementAmount::agreementId)).toList();
   var basis=projects.financialBasis(projectId).orElse(null);
   boolean covered=basis!=null && new HashSet<>(basis.includedAgreementIds()).equals(new HashSet<>(finalized.stream().map(a->a.agreementId()).toList()))
     && finalized.stream().allMatch(a->project.currency().equals(a.currency()));
   // Never add finalized changes to a contract figure that may already include them.
   BigDecimal target=covered?basis.contractRevenue():finalized.isEmpty()?project.contractAmount():null;
   var values=new LinkedHashMap<String,Object>();values.put("project",projectId);values.put("currency",project.currency());values.put("target",target);values.put("basis_revision",basis==null?null:basis.revision());values.put("agreements",finalized);
   return new Context(JsonFingerprint.hash(values),project.currency(),target,finalized.stream().filter(a->project.currency().equals(a.currency())).map(AgreementFacade.FinalizedAgreementAmount::amount).reduce(BigDecimal.ZERO,BigDecimal::add));
 }
 public View get(UUID projectId,UUID actor) {access.assertProjectAccess(actor,projectId);return view(projectId,actor,plans.findById(projectId).orElse(null),context(projectId));}
 @Transactional public View save(UUID projectId,Save request,UUID actor) {
   access.validateInvoicePermission(actor,projectId);projects.lockFinancialContext(projectId);
   var context=context(projectId);var plan=plans.findById(projectId).orElseGet(()->SettlementPlan.create(projectId));
   if(plan.getRevision()!=request.expectedRevision() || !context.hash().equals(request.expectedContextHash())) throw conflict("정산 기준이나 일정이 변경됐습니다. 최신 정보를 확인해 주세요.");
   var ids=new HashSet<UUID>();var invoiceIds=new HashSet<UUID>();var invoices=billing.listInvoices(projectId,actor);
   for(var row:request.rows()) {
     if(!ids.add(row.id()))throw invalid("정산 행 ID가 중복됐습니다.");
     if(row.invoiceId()!=null) {
       if(!invoiceIds.add(row.invoiceId()))throw invalid("청구서를 여러 회차에 중복 연결할 수 없습니다.");
       var invoice=invoices.stream().filter(i->i.id().equals(row.invoiceId())).findFirst().orElseThrow(()->invalid("이 프로젝트의 청구서가 아닙니다."));
       if(invoice.subtotal().compareTo(row.amount())!=0)throw invalid("회차 금액은 연결된 청구서 공급가액과 같아야 합니다.");
     }
   }
   for(var receipt:plan.getReceipts()) if(!invoiceIds.contains(receipt.invoiceId()))throw invalid("입금 확인된 청구서를 정산 계획에서 제거할 수 없습니다.");
   plan.save(context.hash(),request.rows(),actor,BusinessTime.now());plans.saveAndFlush(plan);
   return view(projectId,actor,plan,context);
 }
 @Transactional public View receive(UUID projectId,Receipt request,UUID actor) {
   access.assertCanApprove(actor,projectId);projects.lockFinancialContext(projectId);
   var plan=plans.findById(projectId).orElseThrow(()->invalid("정산 일정이 없습니다."));var context=context(projectId);
   if(plan.getRevision()!=request.expectedRevision() || !Objects.equals(plan.getContextHash(),context.hash()))throw conflict("최신 정산 계획에서 입금 확인해 주세요.");
   var invoice=billing.listInvoices(projectId,actor).stream().filter(i->i.id().equals(request.invoiceId())&&i.status()==com.weave.billing.domain.InvoiceStatus.ISSUED).findFirst().orElseThrow(()->invalid("발행된 청구서만 입금 확인할 수 있습니다."));
   if(plan.getRows().stream().noneMatch(row->request.invoiceId().equals(row.invoiceId())))throw invalid("정산 계획에 연결된 청구서가 아닙니다.");
   if(request.receivedAt().isAfter(BusinessTime.today()))throw invalid("미래 날짜로 입금 확인할 수 없습니다.");
   if(plan.getReceipts().stream().anyMatch(receipt->receipt.invoiceId().equals(request.invoiceId())))return view(projectId,actor,plan,context);
   plan.receive(new ReceiptRecord(invoice.id(),request.receivedAt(),request.note(),actor),actor,BusinessTime.now());plans.saveAndFlush(plan);return view(projectId,actor,plan,context);
 }
 private View view(UUID projectId,UUID actor,SettlementPlan plan,Context context) {
   var rows=plan==null?List.<Row>of():plan.getRows();var receipts=plan==null?List.<ReceiptRecord>of():plan.getReceipts();
   BigDecimal planned=rows.stream().map(Row::amount).reduce(BigDecimal.ZERO,BigDecimal::add),issued=BigDecimal.ZERO,awaiting=BigDecimal.ZERO,pending=BigDecimal.ZERO;
   var invoices=billing.listInvoices(projectId,actor);var received=new HashSet<>(receipts.stream().map(ReceiptRecord::invoiceId).toList());
   for(var row:rows){var invoice=invoices.stream().filter(i->i.id().equals(row.invoiceId())).findFirst().orElse(null);
     if(invoice!=null && invoice.status()==com.weave.billing.domain.InvoiceStatus.ISSUED){issued=issued.add(row.amount());if(!received.contains(invoice.id()))awaiting=awaiting.add(row.amount());}else pending=pending.add(row.amount());}
   boolean stale=plan!=null&&!Objects.equals(plan.getContextHash(),context.hash());var difference=context.target()==null||rows.isEmpty()?null:planned.subtract(context.target());
   return new View(plan==null?0:plan.getRevision(),context.hash(),context.currency(),context.target(),rows.isEmpty()?null:planned,difference,stale,
     rows.isEmpty()?null:issued,rows.isEmpty()?null:awaiting,stale||difference==null||difference.signum()!=0?null:pending,rows,receipts,context.confirmedChangeAmount());
 }
 private static BusinessException invalid(String msg){return new BusinessException(GlobalErrorCode.INVALID_INPUT,msg);}
 private static BusinessException conflict(String msg){return new BusinessException(GlobalErrorCode.CONFLICT,msg);}
}
