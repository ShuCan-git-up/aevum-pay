// SPDX-License-Identifier: MIT
pragma solidity 0.8.24;

import {Test} from "forge-std/Test.sol";
import {ERC20} from "@openzeppelin/contracts/token/ERC20/ERC20.sol";
import {IERC20} from "@openzeppelin/contracts/token/ERC20/IERC20.sol";
import {Pausable} from "@openzeppelin/contracts/utils/Pausable.sol";
import {ReentrancyGuard} from "@openzeppelin/contracts/utils/ReentrancyGuard.sol";
import {InvoicePayment} from "../src/InvoicePayment.sol";
import {AgentVault} from "../src/AgentVault.sol";
import {AgentVaultFactory} from "../src/AgentVaultFactory.sol";
import {MockTUSD8} from "../src/mocks/MockTUSD8.sol";

contract AgentVaultTest is Test {
    MockTUSD8 internal token;
    InvoicePayment internal payment;
    AgentVaultFactory internal factory;
    AgentVault internal vault;

    address internal owner = makeAddr("owner");
    address internal agent = makeAddr("agent");
    address internal merchant = makeAddr("merchant");
    address internal otherMerchant = makeAddr("otherMerchant");
    address internal stranger = makeAddr("stranger");

    uint128 internal constant PER = 20e6;
    uint128 internal constant DAILY = 50e6;
    uint256 internal seq;

    event AgentPaid(
        address indexed agent, uint256 indexed invoiceId, address indexed merchant, uint256 amount, bytes32 memoHash
    );

    function setUp() public {
        vm.warp(1_800_000_000);
        token = new MockTUSD8();
        payment = new InvoicePayment(token, address(this));
        factory = new AgentVaultFactory(payment);
        address[] memory m = new address[](1);
        m[0] = merchant;
        vm.prank(owner);
        vault = factory.createVault(agent, PER, DAILY, uint64(block.timestamp + 30 days), false, m);
        token.mint(owner, 1_000e6);
        vm.startPrank(owner);
        token.approve(address(vault), type(uint256).max);
        vault.deposit(200e6);
        vm.stopPrank();
    }

    function _invoice(address m, address payer, uint256 amount, bool partial_) internal returns (uint256) {
        vm.prank(m);
        return payment.createInvoice(payer, amount, uint64(block.timestamp + 1 days), partial_, bytes32(++seq));
    }

    // ------------------------------------------------------------ happy paths

    function test_factory_setsOwnerAndInitialAgent() public view {
        assertEq(vault.owner(), owner);
        assertEq(factory.vaultsOf(owner)[0], address(vault));
        AgentVault.AgentPolicy memory p = vault.policyOf(agent);
        assertTrue(p.active);
        assertEq(p.maxPerPayment, PER);
        assertEq(p.dailyCap, DAILY);
        assertTrue(vault.merchantAllowed(agent, merchant));
        assertEq(vault.agents().length, 1);
        assertEq(vault.balance(), 200e6);
    }

    function test_agentPay_vaultAsPayer_paysMerchant_resetsAllowance() public {
        uint256 id = _invoice(merchant, address(vault), 15e6, false);
        vm.expectEmit(true, true, true, true);
        emit AgentPaid(agent, id, merchant, 15e6, keccak256("memo"));
        vm.prank(agent);
        vault.agentPay(id, 15e6, keccak256("memo"));
        assertEq(token.balanceOf(merchant), 15e6);
        assertEq(vault.balance(), 185e6);
        assertEq(uint8(payment.statusOf(id)), uint8(InvoicePayment.Status.Paid));
        assertEq(token.allowance(address(vault), address(payment)), 0);
        assertEq(vault.spentToday(agent), 15e6);
        assertEq(vault.remainingToday(agent), 35e6);
    }

    function test_agentPay_openInvoice_locksPayerToVault() public {
        uint256 id = _invoice(merchant, address(0), 10e6, false);
        vm.prank(agent);
        vault.agentPay(id, 10e6, 0);
        assertEq(payment.getInvoice(id).payer, address(vault));
    }

    function test_agentPay_partialInvoice() public {
        uint256 id = _invoice(merchant, address(vault), 30e6, true);
        vm.prank(agent);
        vault.agentPay(id, 10e6, 0);
        assertEq(uint8(payment.statusOf(id)), uint8(InvoicePayment.Status.PartiallyPaid));
    }

    function test_allowAll_paysAnyMerchant() public {
        vm.prank(owner);
        vault.setAgent(agent, PER, DAILY, uint64(block.timestamp + 1 days), true);
        uint256 id = _invoice(otherMerchant, address(vault), 5e6, false);
        vm.prank(agent);
        vault.agentPay(id, 5e6, 0);
        assertEq(token.balanceOf(otherMerchant), 5e6);
    }

    function test_dailyCap_resetsNextUtcDay() public {
        for (uint256 i = 0; i < 2; i++) {
            uint256 id = _invoice(merchant, address(vault), 20e6, false);
            vm.prank(agent);
            vault.agentPay(id, 20e6, 0);
        }
        uint256 id3 = _invoice(merchant, address(vault), 20e6, false);
        vm.prank(agent);
        vm.expectRevert(abi.encodeWithSelector(AgentVault.OverDailyCap.selector, 20e6, 10e6));
        vault.agentPay(id3, 20e6, 0);
        vm.warp((block.timestamp / 1 days + 1) * 1 days);
        vm.prank(agent);
        vault.agentPay(id3, 20e6, 0);
        assertEq(vault.spentToday(agent), 20e6);
    }

    // ------------------------------------------------------------ refusals

    function test_revert_overPerPaymentCap() public {
        uint256 id = _invoice(merchant, address(vault), 25e6, false);
        vm.prank(agent);
        vm.expectRevert(abi.encodeWithSelector(AgentVault.OverPerPaymentCap.selector, 25e6, PER));
        vault.agentPay(id, 25e6, 0);
    }

    function test_revert_merchantNotAllowed() public {
        uint256 id = _invoice(otherMerchant, address(vault), 5e6, false);
        vm.prank(agent);
        vm.expectRevert(abi.encodeWithSelector(AgentVault.MerchantNotAllowed.selector, otherMerchant));
        vault.agentPay(id, 5e6, 0);
    }

    function test_revert_notAgent() public {
        uint256 id = _invoice(merchant, address(vault), 5e6, false);
        vm.prank(stranger);
        vm.expectRevert(abi.encodeWithSelector(AgentVault.NotAgent.selector, stranger));
        vault.agentPay(id, 5e6, 0);
    }

    function test_revert_revokedAgent() public {
        vm.prank(owner);
        vault.revokeAgent(agent);
        uint256 id = _invoice(merchant, address(vault), 5e6, false);
        vm.prank(agent);
        vm.expectRevert(abi.encodeWithSelector(AgentVault.NotAgent.selector, agent));
        vault.agentPay(id, 5e6, 0);
    }

    function test_revert_expiredAgent() public {
        uint256 id = _invoice(merchant, address(vault), 5e6, false);
        uint64 exp = vault.policyOf(agent).expiresAt;
        vm.warp(exp + 1);
        vm.prank(agent);
        vm.expectRevert(abi.encodeWithSelector(AgentVault.AgentExpired.selector, agent, exp));
        vault.agentPay(id, 5e6, 0);
    }

    function test_revert_paused_butWithdrawStillWorks() public {
        uint256 id = _invoice(merchant, address(vault), 5e6, false);
        vm.prank(owner);
        vault.pause();
        vm.prank(agent);
        vm.expectRevert(Pausable.EnforcedPause.selector);
        vault.agentPay(id, 5e6, 0);
        vm.prank(owner);
        vault.withdraw(owner, 200e6);
        assertEq(vault.balance(), 0);
    }

    function test_revert_payerMismatch() public {
        uint256 id = _invoice(merchant, stranger, 5e6, false);
        vm.prank(agent);
        vm.expectRevert(abi.encodeWithSelector(AgentVault.PayerMismatch.selector, id, stranger));
        vault.agentPay(id, 5e6, 0);
    }

    function test_revert_overpayment_and_partialNotAllowed() public {
        uint256 id = _invoice(merchant, address(vault), 5e6, false);
        vm.startPrank(agent);
        vm.expectRevert(abi.encodeWithSelector(AgentVault.Overpayment.selector, id, 6e6, 5e6));
        vault.agentPay(id, 6e6, 0);
        vm.expectRevert(abi.encodeWithSelector(AgentVault.PartialNotAllowed.selector, id));
        vault.agentPay(id, 4e6, 0);
        vm.stopPrank();
    }

    function test_revert_paidOrCancelledOrExpiredInvoice() public {
        uint256 id = _invoice(merchant, address(vault), 5e6, false);
        vm.prank(agent);
        vault.agentPay(id, 5e6, 0);
        vm.prank(agent);
        vm.expectRevert(
            abi.encodeWithSelector(AgentVault.InvoiceNotPayable.selector, id, uint8(InvoicePayment.Status.Paid))
        );
        vault.agentPay(id, 5e6, 0);

        uint256 id2 = _invoice(merchant, address(vault), 5e6, false);
        vm.prank(merchant);
        payment.cancelInvoice(id2);
        vm.prank(agent);
        vm.expectRevert(
            abi.encodeWithSelector(AgentVault.InvoiceNotPayable.selector, id2, uint8(InvoicePayment.Status.Cancelled))
        );
        vault.agentPay(id2, 5e6, 0);

        uint256 id3 = _invoice(merchant, address(vault), 5e6, false);
        vm.warp(block.timestamp + 2 days);
        vm.prank(agent);
        vm.expectRevert(
            abi.encodeWithSelector(AgentVault.InvoiceNotPayable.selector, id3, uint8(InvoicePayment.Status.Expired))
        );
        vault.agentPay(id3, 5e6, 0);
    }

    function test_revert_insufficientBalance() public {
        vm.prank(owner);
        vault.withdraw(owner, 195e6);
        uint256 id = _invoice(merchant, address(vault), 10e6, false);
        vm.prank(agent);
        vm.expectRevert(abi.encodeWithSelector(AgentVault.InsufficientVaultBalance.selector, 10e6, 5e6));
        vault.agentPay(id, 10e6, 0);
    }

    function test_revert_unknownInvoice() public {
        vm.prank(agent);
        vm.expectRevert(abi.encodeWithSelector(InvoicePayment.InvoiceNotFound.selector, 999));
        vault.agentPay(999, 1e6, 0);
    }

    function test_onlyOwner_admin() public {
        vm.startPrank(agent);
        vm.expectRevert(AgentVault.NotOwner.selector);
        vault.withdraw(agent, 1);
        vm.expectRevert(AgentVault.NotOwner.selector);
        vault.setAgent(agent, 100e6, 100e6, uint64(block.timestamp + 1), true);
        vm.expectRevert(AgentVault.NotOwner.selector);
        vault.setMerchant(agent, otherMerchant, true);
        vm.expectRevert(AgentVault.NotOwner.selector);
        vault.revokeAgent(agent);
        vm.expectRevert(AgentVault.NotOwner.selector);
        vault.pause();
        vm.stopPrank();
    }

    function test_invalidPolicy() public {
        vm.startPrank(owner);
        vm.expectRevert(AgentVault.InvalidPolicy.selector);
        vault.setAgent(agent, 0, 10e6, uint64(block.timestamp + 1), false);
        vm.expectRevert(AgentVault.InvalidPolicy.selector);
        vault.setAgent(agent, 20e6, 10e6, uint64(block.timestamp + 1), false);
        vm.expectRevert(AgentVault.InvalidPolicy.selector);
        vault.setAgent(agent, 1e6, 10e6, uint64(block.timestamp), false);
        vm.expectRevert(AgentVault.ZeroAddress.selector);
        vault.setAgent(address(0), 1e6, 10e6, uint64(block.timestamp + 1), false);
        vm.stopPrank();
    }

    function test_constructor_rejectsTokenMismatch() public {
        MockTUSD8 other = new MockTUSD8();
        vm.expectRevert(AgentVault.InvalidPolicy.selector);
        new AgentVault(IERC20(address(other)), payment, owner, address(0), 0, 0, 0, false, new address[](0));
    }

    // ------------------------------------------------------------ fuzz

    /// Any amount either pays exactly within the caps or reverts; daily spending never exceeds the cap.
    function testFuzz_capsAlwaysHold(uint96 a1, uint96 a2, uint96 a3) public {
        uint256[3] memory amts = [uint256(a1 % 30e6) + 1, uint256(a2 % 30e6) + 1, uint256(a3 % 30e6) + 1];
        uint256 spent;
        for (uint256 i = 0; i < 3; i++) {
            uint256 id = _invoice(merchant, address(vault), amts[i], false);
            bool ok = amts[i] <= PER && spent + amts[i] <= DAILY;
            vm.prank(agent);
            if (!ok) vm.expectRevert();
            vault.agentPay(id, amts[i], 0);
            if (ok) spent += amts[i];
            assertLe(vault.spentToday(agent), DAILY);
            assertEq(vault.spentToday(agent), spent);
            assertEq(token.allowance(address(vault), address(payment)), 0);
        }
        assertEq(token.balanceOf(merchant), spent);
        assertEq(vault.balance(), 200e6 - spent);
    }

    function testFuzz_onlyOwnerCanWithdraw(address caller, uint256 amount) public {
        amount = bound(amount, 1, 200e6);
        vm.assume(caller != owner);
        vm.prank(caller);
        vm.expectRevert(AgentVault.NotOwner.selector);
        vault.withdraw(caller, amount);
        vm.prank(owner);
        vault.withdraw(stranger, amount);
        assertEq(token.balanceOf(stranger), amount);
    }
}

/// Token that tries to re-enter agentPay during transferFrom.
contract ReenterToken is ERC20 {
    AgentVault public vault;
    uint256 public id;
    bool public armed;
    bytes public lastRevert;

    constructor() ERC20("Bad", "BAD") {}

    function mint(address to, uint256 a) external {
        _mint(to, a);
    }

    function arm(AgentVault v, uint256 i) external {
        vault = v;
        id = i;
        armed = true;
    }

    function transferFrom(address from, address to, uint256 value) public override returns (bool) {
        if (armed) {
            armed = false;
            try vault.agentPay(id, 1, 0) {
                revert("reentered");
            } catch (bytes memory err) {
                lastRevert = err;
            }
        }
        return super.transferFrom(from, to, value);
    }
}

contract AgentVaultReentrancyTest is Test {
    function test_reentry_isBlocked() public {
        ReenterToken t = new ReenterToken();
        InvoicePayment p = new InvoicePayment(t, address(this));
        address agent = address(this); // the token calls agentPay as itself; use the token as the agent
        address merchant = makeAddr("m");
        AgentVault v = new AgentVault(t, p, address(this), address(t), 10e6, 10e6, uint64(block.timestamp + 1 days), true, new address[](0));
        v.setAgent(agent, 10e6, 10e6, uint64(block.timestamp + 1 days), true);
        t.mint(address(v), 100e6);
        vm.prank(merchant);
        uint256 id = p.createInvoice(address(v), 2e6, uint64(block.timestamp + 1 days), true, bytes32(0));
        t.arm(v, id);
        v.agentPay(id, 1e6, 0);
        assertEq(bytes4(t.lastRevert()), ReentrancyGuard.ReentrancyGuardReentrantCall.selector);
        assertEq(t.balanceOf(merchant), 1e6);
    }
}
